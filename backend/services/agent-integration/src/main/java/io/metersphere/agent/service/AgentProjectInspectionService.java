package io.metersphere.agent.service;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import jakarta.annotation.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class AgentProjectInspectionService {
    @Resource private JdbcTemplate jdbc;
    @Resource private AgentBusinessAccess access;
    @Resource private AgentProjectService projects;
    @Resource private GlobalAssetCatalogService assets;
    @Resource private TestAssetCatalogService catalog;

    private Object inspectAsset(String name,String project,Map<String,Object> args) {
        String type=AgentStatusService.text(args,"assetType",64);
        String id=AgentStatusService.text(args,"assetId",128);
        var asset=assets.detail(project,type,id);
        if (!(args.getOrDefault("page",1) instanceof Number page) || page.intValue()<1 ||
                page.intValue()>100 || page.intValue()!=page.doubleValue()) throw new MSException("AGENT_VALIDATION_ERROR");
        if ("asset.duplicate.search".equals(name)) {
            var candidates=assets.searchByTypes(project,List.of(type),null,"PUBLISHED",null,page.intValue(),50);
            var matches=new ArrayList<Map<String,Object>>();
            for (var row:candidates.getList()) {
                if (Objects.equals(row.getId(),id) && Objects.equals(asset.getProjectId(),row.getProjectId())) continue;
                boolean hash=asset.getContentHash()!=null && !asset.getContentHash().isBlank()
                        && asset.getContentHash().equals(row.getContentHash());
                boolean sameName=asset.getName()!=null && !asset.getName().isBlank()
                        && asset.getName().strip().equalsIgnoreCase(Objects.toString(row.getName(),"").strip());
                if (hash || sameName) matches.add(Map.of("assetId",row.getId(),"match",hash?"CONTENT_HASH":"NAME"));
            }
            return Map.of("items",matches,"page",page,"hasMore",candidates.getTotal()>50L*page.intValue());
        }
        var links=catalog.relations(asset.getProjectId(),type,id,null,null,page.intValue(),50);
        var edges=new ArrayList<Map<String,Object>>();
        for (var link:links.getList()) {
            boolean outgoing=id.equals(link.getSourceAssetId()) && type.equals(link.getSourceAssetType());
            if (!outgoing && !(id.equals(link.getTargetAssetId()) && type.equals(link.getTargetAssetType()))) continue;
            String neighbor=outgoing?link.getTargetAssetId():link.getSourceAssetId();
            String kind=outgoing?link.getTargetAssetType():link.getSourceAssetType();
            try {
                var other=assets.detail(project,kind,neighbor);
                edges.add(Map.of("direction",outgoing?"OUT":"IN","assetType",kind,"assetId",other.getId(),
                        "relation",link.getRelationType(),"state","READABLE"));
            } catch (MSException unavailable) {
                edges.add(Map.of("direction",outgoing?"OUT":"IN","state","UNRESOLVED"));
            }
        }
        var result=new LinkedHashMap<String,Object>();
        result.put("assetId",id);
        result.put("page",page);
        result.put("hasMore",links.getTotal()>50L*page.intValue());
        result.put("edges",edges);
        if ("asset.health.check".equals(name)) {
            result.put("publicationStatus",asset.getStatus());
            result.put("hasVersion",asset.getAssetVersionId()!=null);
            result.put("unresolvedOnPage",edges.stream().filter(e->"UNRESOLVED".equals(e.get("state"))).count());
        }
        return result;
    }

    private static final String PLAN_CASES = """
        FROM plan_functional_case_effective r
        JOIN functional_case c ON c.id=r.functional_case_id AND c.deleted=0
        JOIN project pr ON pr.id=c.project_id
        JOIN project_version pv ON pv.id=c.version_id
        JOIN test_plan_collection tc ON tc.id=r.test_plan_collection_id
        WHERE r.test_plan_id=? AND c.project_id=?
        """;

    private Map<String,Object> page(String sql,Map<String,Object> args,Object... parameters) {
        if (!(args.getOrDefault("page",1) instanceof Number page) || page.intValue()<1 ||
                page.intValue()>10000 || page.intValue()!=page.doubleValue()) throw new MSException("AGENT_VALIDATION_ERROR");
        var rows=jdbc.queryForList(sql+" LIMIT 51 OFFSET "+((page.intValue()-1)*50),parameters);
        return Map.of("page",page,"items",rows.subList(0,Math.min(50,rows.size())),"hasMore",rows.size()>50);
    }

    public Object inspect(String name,Map<String,Object> args) {
        String project=projects.resolveProjectId(AgentStatusService.text(args,"projectId",64));
        if (name.startsWith("asset.")) return inspectAsset(name,project,args);
        if (name.equals("project.members.list")) {
            access.project(project,PermissionConstants.PROJECT_USER_READ,false,AgentTokenScope.PROJECT_READ);
            return page("""
                    SELECT DISTINCT u.id,u.name,u.enable FROM user_role_relation r JOIN user u ON r.user_id=u.id
                    WHERE r.source_id=? AND u.deleted=0 ORDER BY u.id
                    """,args,project);
        }
        if (name.equals("project.version.list")) {
            access.project(project,PermissionConstants.PROJECT_VERSION_READ,false,AgentTokenScope.PROJECT_READ);
            return page("SELECT id,name,status,latest FROM project_version WHERE project_id=? ORDER BY create_time DESC,id",args,project);
        }
        if (name.equals("project.permissions.get")) {
            String user=access.activeToken(AgentTokenScope.PROJECT_READ).getUserId();
            var permissions=new LinkedHashMap<String,Boolean>();
            for (String key: List.of(PermissionConstants.FUNCTIONAL_CASE_READ,PermissionConstants.FUNCTIONAL_CASE_READ_UPDATE,
                    PermissionConstants.TEST_PLAN_READ,PermissionConstants.TEST_PLAN_READ_EXECUTE,PermissionConstants.TEST_PLAN_READ_UPDATE,
                    PermissionConstants.TEST_PLAN_REPORT_READ,PermissionConstants.CASE_REVIEW_REVIEW,
                    PermissionConstants.PROJECT_USER_READ,PermissionConstants.PROJECT_VERSION_READ))
                permissions.put(key,access.userHasPermission(user,project,key));
            return Map.of("projectId",project,"userId",user,"permissions",permissions);
        }
        String plan=AgentStatusService.text(args,"testPlanId",64);
        access.project(project,PermissionConstants.TEST_PLAN_READ,false,AgentTokenScope.PLAN_READ);
        access.plan(project,plan);
        if (name.equals("test_plan.report.get")) {
            access.project(project,PermissionConstants.TEST_PLAN_REPORT_READ,false,AgentTokenScope.PLAN_READ);
            var rows=jdbc.queryForList("""
                    SELECT id,name,exec_status AS execStatus,result_status AS resultStatus,pass_rate AS passRate,
                           execute_rate AS executeRate,start_time AS startTime,end_time AS endTime
                    FROM test_plan_report WHERE project_id=? AND test_plan_id=? AND id=? AND deleted=0
                    """,project,plan,AgentStatusService.text(args,"reportId",64));
            if (rows.size()!=1) throw AgentBusinessAccess.denied();
            return rows.getFirst();
        }
        access.project(project,PermissionConstants.FUNCTIONAL_CASE_READ,false,AgentTokenScope.FUNCTIONAL_READ);
        if (name.equals("test_plan.failed.cases"))
            return page("SELECT c.id AS caseId,c.name,r.id AS testPlanCaseId,r.last_exec_result AS status,r.status_source AS statusSource "+
                    PLAN_CASES+" AND r.last_exec_result IN ('ERROR','BLOCKED') ORDER BY r.id",args,plan,project);
        if (!name.equals("test_plan.progress")) throw new MSException("AGENT_VALIDATION_ERROR");
        return jdbc.queryForMap("""
                SELECT COUNT(*) AS total,COUNT(IF(r.last_exec_result='SUCCESS',1,NULL)) AS passed,
                       COUNT(IF(r.last_exec_result='ERROR',1,NULL)) AS failed,
                       COUNT(IF(r.last_exec_result='BLOCKED',1,NULL)) AS blocked,
                       COUNT(IF(r.last_exec_result='SKIP',1,NULL)) AS skipped,
                       COUNT(IF(r.last_exec_result IS NULL OR r.last_exec_result IN ('','PENDING','UN_EXECUTED'),1,NULL)) AS pending,
                       COUNT(r.status_source) AS manualAdjustments
                """+PLAN_CASES,plan,project);
    }
}
