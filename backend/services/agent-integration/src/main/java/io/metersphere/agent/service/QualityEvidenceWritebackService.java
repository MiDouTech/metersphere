package io.metersphere.agent.service;

import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.plan.constants.TestPlanResourceConfig;
import io.metersphere.plan.dto.request.TestPlanCaseRunRequest;
import io.metersphere.plan.service.TestPlanFunctionalCaseService;
import io.metersphere.plan.service.TestPlanManagementService;
import io.metersphere.plan.service.TestPlanService;
import io.metersphere.sdk.constants.HttpMethodConstants;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.system.dto.LogInsertModule;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class QualityEvidenceWritebackService {
    public record Commit(QualityEvidence.Input input, String planId, String id, String caseId, String revision,
                         String requestId, Object confirmed, String mode, String expectation) {}
    public record Item(String id, String caseId, String name, String revision, String result) {}
    public record Receipt(String requestId, String planId, String caseId, String result, long createdAt,
                          int missing, int extra, int duplicateRows, String expectation) {}
    private record Saved(String operation, String fingerprint, Receipt receipt) {}

    private final JdbcTemplate jdbc;
    private final AgentExecutionReuseAccess access;
    private final TestPlanManagementService management;
    private final TestPlanFunctionalCaseService cases;
    private final TestPlanService plans;

    public QualityEvidenceWritebackService(JdbcTemplate jdbc, AgentExecutionReuseAccess access,
            TestPlanManagementService management, TestPlanFunctionalCaseService cases, TestPlanService plans) {
        this.jdbc=jdbc;
        this.access=access;
        this.management=management;
        this.cases=cases;
        this.plans=plans;
    }

    private static void valid(boolean condition) {
        if (!condition) throw new BusinessGovernanceException("QUALITY_WRITEBACK_INVALID",
                "请核对项目、计划、用例及预期，仅允许确认后的正式 CSV 比对结果写入");
    }

    private static void id(String value) {
        valid(value!=null && value.matches("[A-Za-z0-9_.:-]{1,64}"));
    }

    private static BusinessGovernanceException conflict() {
        return new BusinessGovernanceException("QUALITY_WRITEBACK_CONFLICT",
                "计划、用例或执行结果已变化，请刷新并重新核对");
    }

    private String authorize(String project) {
        id(project);
        // AgentExecutionReuseAccess checks the authenticated Shiro session when no Agent Token is present.
        if (AgentTokenContext.get()!=null) throw AgentBusinessAccess.denied();
        String actor=access.authorize(project,false,PermissionConstants.AI_EXECUTION_READ,null);
        access.authorize(project,true,PermissionConstants.AI_EXECUTION_RUN,null);
        access.authorize(project,false,PermissionConstants.TEST_PLAN_READ,null);
        access.authorize(project,true,PermissionConstants.TEST_PLAN_READ_EXECUTE,null);
        access.authorize(project,false,PermissionConstants.FUNCTIONAL_CASE_READ,null);
        if (actor==null || actor.isBlank()) throw AgentBusinessAccess.denied();
        return actor;
    }

    private void executable(String project,String plan,boolean lock) {
        id(plan);
        var rows=jdbc.queryForList("""
                SELECT id FROM test_plan WHERE project_id=? AND id=? AND type='TEST_PLAN'
                AND status IN ('NOT_ARCHIVED','PREPARED','UNDERWAY','COMPLETED')
                """+(lock?" FOR UPDATE":""),String.class,project,plan);
        if (!rows.equals(List.of(plan))) throw conflict();
        management.checkModuleIsOpen(plan,TestPlanResourceConfig.CHECK_TYPE_TEST_PLAN,List.of(
                TestPlanResourceConfig.CONFIG_TEST_PLAN,TestPlanResourceConfig.CONFIG_TEST_PLAN_FUNCTIONAL_CASE));
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM test_plan_report WHERE test_plan_id=? AND deleted=0
                              AND exec_status IN ('RUNNING','RERUNNING','PENDING'))
                    OR EXISTS(SELECT 1 FROM ai_execution_task WHERE test_plan_id=?
                              AND status NOT IN ('SUCCESS','PARTIAL_SUCCESS','FAILED','CANCELED','EXPIRED'))
                """,Boolean.class,plan,plan))) throw conflict();
    }

    private static final String SELECT_CASES="""
            SELECT r.id, c.id, c.name, e.last_exec_result, c.update_time, c.last_execute_time,
                   c.last_execute_result, c.version_id, r.last_exec_time, r.last_exec_result,
                   r.create_time, r.test_plan_collection_id, p.update_time, e.last_exec_time, e.status_source, p.status
            FROM test_plan_functional_case r
            JOIN test_plan p ON p.id=r.test_plan_id
            JOIN test_plan_collection tc ON tc.id=r.test_plan_collection_id AND tc.test_plan_id=p.id AND tc.type='FUNCTIONAL'
            JOIN functional_case c ON c.id=r.functional_case_id AND c.project_id=p.project_id
            JOIN plan_functional_case_effective e ON e.id=r.id
            WHERE p.project_id=? AND p.id=? AND p.type='TEST_PLAN' AND p.status IN ('NOT_ARCHIVED','PREPARED','UNDERWAY','COMPLETED')
              AND c.deleted=0 AND c.latest=1
            """;

    private static Item item(String project,String plan,ResultSet rs) throws SQLException {
        var revision=AgentRequestFingerprint.hash(Arrays.asList(project,plan,rs.getString(1),rs.getString(2),
                rs.getString(4),rs.getString(5),rs.getString(6),rs.getString(7),rs.getString(8),rs.getString(9),
                rs.getString(10),rs.getString(11),rs.getString(12),rs.getString(13),rs.getString(14),rs.getString(15),rs.getString(16)));
        return new Item(rs.getString(1),rs.getString(2),rs.getString(3),revision,rs.getString(4));
    }

    public List<Item> cases(String project,String plan,int page) {
        authorize(project);
        valid(page>=1 && page<=100000);
        executable(project,plan,false);
        return jdbc.query(SELECT_CASES+" ORDER BY r.pos,r.id LIMIT 30 OFFSET ?",
                (rs,i)->item(project,plan,rs),project,plan,(page-1)*30);
    }

    private Item lockedCase(Commit req) {
        String project=req.input.projectId();
        var rows=jdbc.query(SELECT_CASES+" AND r.id=? AND c.id=? FOR UPDATE",
                (rs,i)->item(project,req.planId,rs),project,req.planId,req.id,req.caseId);
        if (rows.size()!=1 || !req.id.equals(rows.getFirst().id) || !req.caseId.equals(rows.getFirst().caseId))
            throw conflict();
        return rows.getFirst();
    }

    private static final String RECEIPT_COLUMNS="""
            request_id,plan_id,case_id,execution_result,created_at,
            missing_count,extra_count,duplicate_rows,expectation
            """;

    private static Receipt readReceipt(ResultSet rs) throws SQLException {
        return new Receipt(rs.getString("request_id"),rs.getString("plan_id"),rs.getString("case_id"),
                rs.getString("execution_result"),rs.getLong("created_at"),rs.getInt("missing_count"),
                rs.getInt("extra_count"),rs.getInt("duplicate_rows"),rs.getString("expectation"));
    }

    public List<Receipt> receipts(String project,int page) {
        String actor=authorize(project);
        if (page<1 || page>100000) throw new BusinessGovernanceException(
                "QUALITY_RECEIPT_PAGE_INVALID","请提供 1 至 100000 之间的页码");
        return jdbc.query("SELECT "+RECEIPT_COLUMNS+"""
                FROM agent_quality_evidence_writeback WHERE project_id=? AND actor_id=?
                ORDER BY created_at DESC,request_id DESC LIMIT 20 OFFSET ?
                """,(rs,i)->readReceipt(rs),project,actor,(page-1)*20);
    }

    private Saved saved(String project,String actor,String requestId) {
        var rows=jdbc.query("SELECT operation_id,fingerprint,"+RECEIPT_COLUMNS+"""
                FROM agent_quality_evidence_writeback WHERE project_id=? AND actor_id=? AND request_id=?
                """,(rs,i)->new Saved(rs.getString("operation_id"),rs.getString("fingerprint"),readReceipt(rs)),
                project,actor,requestId);
        if (rows.size()!=1) throw new BusinessGovernanceException("QUALITY_RECEIPT_NOT_ACCESSIBLE",
                "当前项目暂无本人的该笔回执，请核对请求号或稍后查询");
        return rows.getFirst();
    }

    public Receipt receipt(String project,String requestId) {
        id(requestId);
        return saved(project,authorize(project),requestId).receipt;
    }

    @Transactional(isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public Receipt commit(Commit req) {
        valid(req!=null && req.input!=null && Boolean.TRUE.equals(req.confirmed)
                && "FORMAL".equals(req.mode) && "COMPARE".equals(req.input.kind())
                && ("EQUAL".equals(req.expectation) || "DIFFERENT".equals(req.expectation))
                && req.revision!=null && req.revision.matches("[a-f0-9]{64}"));
        id(req.requestId);
        id(req.planId);
        id(req.id);
        id(req.caseId);
        String project=req.input.projectId();
        String actor=authorize(project);
        var diff=(QualityEvidence.Difference)QualityEvidence.analyze(req.input);
        boolean equal=diff.missing()==0 && diff.extra()==0 && diff.duplicateRows()==0;
        String result=(equal=="EQUAL".equals(req.expectation))?"SUCCESS":"ERROR";
        String fingerprint=AgentRequestFingerprint.hash(List.of(project,req.planId,req.id,req.caseId,req.revision,
                req.expectation,req.input.column(),DigestUtils.sha256Hex(req.input.reference()),DigestUtils.sha256Hex(req.input.actual())));
        String operation=UUID.randomUUID().toString();
        // A competing retry waits for this unique key. Neither receipt nor execution is visible before commit.
        jdbc.update("""
                INSERT INTO agent_quality_evidence_writeback
                (project_id,actor_id,request_id,operation_id,fingerprint,plan_id,relation_id,case_id,source_revision,
                 expectation,execution_result,missing_count,extra_count,duplicate_rows,created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE request_id=request_id
                """,project,actor,req.requestId,operation,fingerprint,req.planId,req.id,req.caseId,req.revision,
                req.expectation,result,diff.missing(),diff.extra(),diff.duplicateRows(),System.currentTimeMillis());
        Saved row=saved(project,actor,req.requestId);
        if (!fingerprint.equals(row.fingerprint)) throw new BusinessGovernanceException("QUALITY_REQUEST_CONFLICT",
                "该请求号已登记其他内容，请先查询原回执");
        if (!operation.equals(row.operation)) {
            authorize(project);
            return row.receipt;
        }
        executable(project,req.planId,true);
        if (!req.revision.equals(lockedCase(req).revision)) throw conflict();
        if (!actor.equals(authorize(project))) throw AgentBusinessAccess.denied();
        var run=new TestPlanCaseRunRequest();
        run.setProjectId(project);
        run.setTestPlanId(req.planId);
        run.setId(req.id);
        run.setCaseId(req.caseId);
        run.setLastExecResult(result);
        run.setPlanCommentFileIds(List.of());
        run.setContent("CSV 正式核对 · "+("EQUAL".equals(req.expectation)?"预期一致":"预期存在差异")
                +" · 缺少 "+diff.missing()+" · 多出 "+diff.extra()+" · 重复 "+diff.duplicateRows()
                +" · 回执 "+req.requestId);
        cases.run(run,new LogInsertModule(actor,"/ai/quality/evidence/commit",HttpMethodConstants.POST.name()));
        plans.setActualStartTime(req.planId);
        var after=lockedCase(req);
        if (!result.equals(after.result) || after.revision.equals(req.revision)) throw conflict();
        return row.receipt;
    }
}
