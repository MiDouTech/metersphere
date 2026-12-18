package io.metersphere.agent.service;

import io.metersphere.sdk.constants.PermissionConstants;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly=true)
public class PlanRequirementService {
    private final JdbcTemplate jdbc;
    private final GlobalAssetAccess assets;
    private final AgentExecutionReuseAccess projects;

    public PlanRequirementService(JdbcTemplate jdbc, GlobalAssetAccess assets, AgentExecutionReuseAccess projects) {
        this.jdbc=jdbc;
        this.assets=assets;
        this.projects=projects;
    }

    public record Requirement(String caseId,String caseName,long revision,Long declaredRevision,
                              String assetId,String assetName,String versionId,String currentVersionId,
                              Integer quantity,String status) {}
    public record Page(List<Requirement> items,boolean hasMore) {}

    // A case can appear in multiple collections. Its demand is counted once. Old revisions are
    // reported only when there is no declaration for the active revision of that case.
    private static final String ROWS="""
        SELECT c.id AS case_id,c.name AS case_name,c.update_time,d.case_revision,d.quantity,
               a.id AS asset_id,a.name AS asset_name,a.current_version_id,d.version_id,
               v.parse_status,v.metadata_json,a.format,
               EXISTS(SELECT 1 FROM data_asset_source_quarantine q WHERE q.asset_id=a.id AND q.restored=0) AS archived
          FROM functional_case c
          LEFT JOIN functional_case_data_requirement d
            ON d.case_id=c.id AND d.project_id=c.project_id AND d.organization_id=?
           AND d.case_revision=(SELECT COALESCE(MAX(CASE WHEN r.case_revision=c.update_time THEN r.case_revision END),
                                                MAX(r.case_revision))
                                  FROM functional_case_data_requirement r
                                 WHERE r.project_id=c.project_id AND r.organization_id=d.organization_id AND r.case_id=c.id)
          LEFT JOIN data_asset a
            ON a.id=d.asset_id AND a.organization_id=d.organization_id AND a.deleted=0
          LEFT JOIN data_asset_version v ON v.asset_id=a.id AND v.id=d.version_id
         WHERE c.project_id=? AND c.deleted=0
           AND EXISTS(SELECT 1 FROM plan_functional_case_effective rel
                       WHERE rel.test_plan_id=? AND rel.functional_case_id=c.id)
        """;
    private static final String PAGE_ORDER=" ORDER BY c.id,d.asset_id LIMIT 31 OFFSET ?";

    public Page list(String project,String plan,int page) {
        return query(project,plan,page,null);
    }

    public Page forCase(String project,String plan,String caseId) {
        if(caseId==null || !caseId.matches("[A-Za-z0-9_-]{1,64}"))
            throw new BusinessGovernanceException("PLAN_REQUIREMENT_INVALID","请核对用例编号");
        var result=query(project,plan,1,caseId);
        if(result.items().isEmpty() || result.items().stream().anyMatch(row -> !caseId.equals(row.caseId())))
            throw new BusinessGovernanceException("PLAN_REQUIREMENT_NOT_ACCESSIBLE","用例不在当前计划的有效范围内");
        return result;
    }

    private Page query(String project,String plan,int page,String caseId) {
        if(project==null || !project.matches("[A-Za-z0-9_-]{1,64}") || plan==null
            || !plan.matches("[A-Za-z0-9_-]{1,64}") || page<1 || page>100000)
            throw new BusinessGovernanceException("PLAN_REQUIREMENT_INVALID","请核对项目、计划及页码");
        var scope=assets.authorize(project,"TEST_DATA_ASSET:READ");
        for(String permission:List.of("AI_EXECUTION:READ",PermissionConstants.TEST_PLAN_READ,PermissionConstants.FUNCTIONAL_CASE_READ)) {
            if(!scope.actorId().equals(projects.authorize(project,false,permission,null)))
                throw AgentBusinessAccess.denied();
        }
        var found=jdbc.queryForList("""
            SELECT p.id FROM test_plan p JOIN project pr ON pr.id=p.project_id
            WHERE p.id=? AND p.project_id=? AND p.type='TEST_PLAN' AND pr.organization_id=?
              AND pr.deleted=0 AND pr.enable=1
            """,String.class,plan,project,scope.organizationId());
        if(found.size()!=1 || !plan.equals(found.getFirst()))
            throw new BusinessGovernanceException("PLAN_REQUIREMENT_NOT_ACCESSIBLE","计划不存在或不属于当前项目");
        var rows=caseId==null
            ? jdbc.query(ROWS+PAGE_ORDER,this::read,scope.organizationId(),project,plan,(page-1)*30)
            : jdbc.query(ROWS+" AND c.id=?"+PAGE_ORDER,this::read,scope.organizationId(),project,plan,caseId,0);
        return new Page(rows.stream().limit(30).toList(),rows.size()>30);
    }

    private Requirement read(ResultSet rs,int index) throws SQLException {
        String asset=rs.getString("asset_id");
        long revision=rs.getLong("update_time");
        Long declared=rs.getObject("case_revision",Long.class);
        String current=rs.getString("current_version_id");
        String bound=asset==null?null:rs.getString("version_id");
        String status;
        if(declared==null)status="UNDECLARED";
        else if(declared!=revision)status="STALE_CASE";
        else if(asset==null || rs.getBoolean("archived"))status="UNAVAILABLE";
        else if(bound==null || !bound.equals(current))status="STALE_VERSION";
        else if(!"READY".equals(rs.getString("parse_status")) && !"SUCCESS".equals(rs.getString("parse_status")))
            status="UNAVAILABLE";
        else if(!"JSON".equals(rs.getString("format")))status="UNSUPPORTED";
        else {
            var metadata=DataAssetMetadata.decode(rs.getString("metadata_json"));
            status=DataAssetMetadata.reuseState(rs.getString("asset_name"),metadata.get("reuse"));
            if("REUSABLE".equals(status))status=DataAssetMetadata.reuseState(metadata.get("name"),metadata.get("reuse"));
        }
        return new Requirement(rs.getString("case_id"),rs.getString("case_name"),revision,declared,
            asset,rs.getString("asset_name"),bound,current,rs.getObject("quantity",Integer.class),status);
    }
}
