package io.metersphere.agent.controller;

import io.metersphere.agent.dto.AgentApiErrorDTO;
import io.metersphere.agent.service.*;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.system.controller.handler.annotation.NoResultHolder;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value={"/ai/quality/plans","/api/ai/quality/plans"}, produces="application/json")
public class QualityPlanController {
    private final JdbcTemplate jdbc;
    private final AgentExecutionReuseAccess access;

    public QualityPlanController(JdbcTemplate jdbc, AgentExecutionReuseAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    private void authorize(String project) {
        if (project == null || !project.matches("[A-Za-z0-9_-]{1,64}")) throw invalid();
        access.authorize(project,false,"AI_EXECUTION:READ",null);
        access.authorize(project,false,PermissionConstants.TEST_PLAN_READ,null);
    }

    private static BusinessGovernanceException invalid() {
        return new BusinessGovernanceException("QUALITY_PLAN_INVALID","请检查项目、计划或页码");
    }

    public record Plan(String id,String name) {}
    public record Count(String kind,String result,long amount) {}

    @GetMapping
    public List<Plan> plans(@RequestParam String projectId, @RequestParam(defaultValue="1") int page) {
        authorize(projectId);
        if (page < 1 || page > 100000) throw invalid();
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId),"QUALITY_PLANS",() ->
            jdbc.query("""
                SELECT id,name FROM test_plan WHERE project_id=? AND type='TEST_PLAN'
                ORDER BY create_time DESC,id DESC LIMIT 30 OFFSET ?
                """,(rs,n) -> new Plan(rs.getString(1),rs.getString(2)),projectId,(page-1)*30));
    }

    @GetMapping("/summary")
    @Transactional(readOnly=true)
    public List<Count> summary(@RequestParam String projectId,@RequestParam String planId) {
        authorize(projectId);
        checkPlan(projectId,planId);
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId),"QUALITY_PLAN_SUMMARY",() -> {
            return jdbc.query("""
                SELECT 'FUNCTIONAL', r.last_exec_result, COUNT(*) FROM plan_functional_case_effective r
                JOIN functional_case c ON c.id=r.functional_case_id
                WHERE r.test_plan_id=? AND c.deleted=false GROUP BY r.last_exec_result
                UNION ALL
                SELECT 'API_CASE', r.last_exec_result, COUNT(*) FROM test_plan_api_case r
                JOIN api_test_case c ON c.id=r.api_case_id
                WHERE r.test_plan_id=? AND c.deleted=false GROUP BY r.last_exec_result
                UNION ALL
                SELECT 'API_SCENARIO', r.last_exec_result, COUNT(*) FROM test_plan_api_scenario r
                JOIN api_scenario c ON c.id=r.api_scenario_id
                WHERE r.test_plan_id=? AND c.deleted=false GROUP BY r.last_exec_result
                """,(rs,n)->new Count(rs.getString(1),rs.getString(2),rs.getLong(3)),planId,planId,planId);
        });
    }

    private void checkPlan(String projectId,String planId) {
        if (planId == null || !planId.matches("[A-Za-z0-9_-]{1,64}")) throw invalid();
        ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId),"QUALITY_PLAN_CHECK",() -> {
            if (!Long.valueOf(1).equals(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM test_plan WHERE project_id=? AND id=? AND type='TEST_PLAN'",
                    Long.class,projectId,planId)))
                throw new BusinessGovernanceException("QUALITY_PLAN_NOT_ACCESSIBLE","计划不存在或不属于当前项目");
            return true;
        });
    }

    public record Capture(String projectId,String planId,String requestId) {}
    public record Snapshot(long capturedAt, List<Count> counts) {}
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    private static Snapshot decode(java.sql.ResultSet row,int index) throws java.sql.SQLException {
        try {
            return new Snapshot(row.getLong(1),List.of(JSON.readValue(row.getString(2),Count[].class)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessGovernanceException("QUALITY_SNAPSHOT_INVALID","计划快照读取失败，请联系管理员",e);
        }
    }

    @GetMapping("/snapshots")
    public List<Snapshot> history(@RequestParam String projectId,@RequestParam String planId) {
        authorize(projectId);
        access.authorize(projectId,false,PermissionConstants.TEST_PLAN_REPORT_READ,null);
        checkPlan(projectId,planId);
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",projectId),"QUALITY_HISTORY",() ->
            jdbc.query("""
                SELECT captured_at,counts_json FROM agent_quality_plan_snapshot WHERE project_id=? AND plan_id=?
                ORDER BY captured_at DESC,actor_id,request_id LIMIT 30
                """,QualityPlanController::decode,projectId,planId));
    }

    @PostMapping("/snapshots")
    @Transactional
    public Snapshot capture(@RequestBody Capture body) {
        authorize(body.projectId);
        access.authorize(body.projectId,false,PermissionConstants.TEST_PLAN_REPORT_READ,null);
        var actor = access.authorize(body.projectId,true,PermissionConstants.TEST_PLAN_READ_EXECUTE,null);
        if (body.requestId == null || !body.requestId.matches("[A-Za-z0-9_-]{8,64}")) throw invalid();
        return ExecutionFlowDiagnostics.invoke(Map.of("projectId",body.projectId,"requestId",body.requestId),
                "QUALITY_CAPTURE",() -> {
            var current = summary(body.projectId,body.planId);
            String encoded;
            try {
                encoded = JSON.writeValueAsString(current);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new BusinessGovernanceException("QUALITY_SNAPSHOT_INVALID","计划快照生成失败，请稍后重试",e);
            }
            jdbc.update("""
                INSERT INTO agent_quality_plan_snapshot(project_id,plan_id,actor_id,request_id,captured_at,counts_json)
                VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE captured_at=captured_at
                """,body.projectId,body.planId,actor,body.requestId,System.currentTimeMillis(),encoded);
            return jdbc.queryForObject("""
                SELECT captured_at,counts_json FROM agent_quality_plan_snapshot
                WHERE project_id=? AND plan_id=? AND actor_id=? AND request_id=? FOR UPDATE
                """,QualityPlanController::decode,body.projectId,body.planId,actor,body.requestId);
        });
    }

    @NoResultHolder
    @ExceptionHandler(Exception.class)
    public ResponseEntity<AgentApiErrorDTO> handle(Exception error, HttpServletRequest request) {
        return new BusinessGovernanceExceptionHandler().handle(error,request);
    }
}
