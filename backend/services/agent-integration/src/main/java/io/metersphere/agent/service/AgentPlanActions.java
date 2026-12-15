package io.metersphere.agent.service;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.functional.request.ReviewFunctionalCaseRequest;
import io.metersphere.functional.service.ReviewFunctionalCaseService;
import io.metersphere.plan.dto.request.*;
import io.metersphere.plan.service.*;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.uid.IDGenerator;
import jakarta.annotation.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class AgentPlanActions {
    @Resource private JdbcTemplate jdbc;
    @Resource private AgentOperationExecutor operations;
    @Resource private AgentBusinessAccess access;
    @Resource private AgentMcpMaintenanceService maintenance;
    @Resource private TestPlanFunctionalCaseService cases;
    @Resource private TestPlanReportService reports;
    @Resource private TestPlanExecuteService executions;
    @Resource private TestPlanService plans;
    @Resource private ReviewFunctionalCaseService reviews;

    public Object execute(String name, Map<String,Object> args) {
        if (!Boolean.TRUE.equals(args.get("confirm"))) throw new MSException("AGENT_VALIDATION_ERROR");
        String project=AgentStatusService.text(args,"projectId",64);
        String requestId=AgentStatusService.text(args,"requestId",128);
        if ("case_review.submit".equals(name)) {
            String review=AgentStatusService.text(args,"reviewId",64);
            String id=AgentStatusService.text(args,"caseId",64);
            String verdict=AgentStatusService.text(args,"status",20);
            if (!Set.of("PASS","UN_PASS").contains(verdict)) throw new MSException("AGENT_VALIDATION_ERROR");
            String content=AgentStatusService.text(args,"comment",2000);
            Runnable check=()->{
                access.project(project,PermissionConstants.CASE_REVIEW_REVIEW,true,AgentTokenScope.REVIEW_WRITE);
                access.caseProject(id,project,PermissionConstants.FUNCTIONAL_CASE_READ,true,AgentTokenScope.FUNCTIONAL_READ);
                if (jdbc.queryForList("SELECT id FROM case_review WHERE id=? AND project_id=?",review,project).isEmpty())
                    throw AgentBusinessAccess.denied();
            };
            return operations.execute(name,requestId,args,Map.class,check,()->{
                String actor=access.activeToken(AgentTokenScope.REVIEW_WRITE).getUserId();
                var rules=jdbc.queryForList("""
                        SELECT r.review_pass_rule FROM case_review r JOIN case_review_functional_case c ON r.id=c.review_id
                        WHERE r.project_id=? AND r.id=? AND c.case_id=? AND r.status<>'ARCHIVED' FOR UPDATE
                        """,String.class,project,review,id);
                if (rules.size()!=1) throw new MSException("AGENT_REVIEW_STATE_CONFLICT");
                var input=new ReviewFunctionalCaseRequest();
                input.setProjectId(project);
                input.setReviewId(review);
                input.setCaseId(id);
                input.setStatus(verdict);
                input.setReviewPassRule(rules.getFirst());
                input.setContent(org.springframework.web.util.HtmlUtils.htmlEscape(content));
                reviews.saveReview(input,actor);
                return Map.of("reviewId",review,"caseId",id,"submittedStatus",verdict);
            });
        }
        String plan=AgentStatusService.text(args,"testPlanId",64);
        String permission=switch(name) {
            case "test_plan.start","test_plan.finish","test_plan.report.generate" -> PermissionConstants.TEST_PLAN_READ_EXECUTE;
            case "test_plan.assignee.batch" -> PermissionConstants.TEST_PLAN_READ_UPDATE;
            default -> throw new MSException("AGENT_VALIDATION_ERROR");
        };
        Runnable check=()->{
            access.project(project,permission,true,AgentTokenScope.PLAN_WRITE);
            access.plan(project,plan);
        };
        return operations.execute(name,requestId,args,Map.class,check,()->{
            maintenance.lockEditablePlan(project,plan,permission);
            String user=access.activeToken(AgentTokenScope.PLAN_WRITE).getUserId();
            if ("test_plan.assignee.batch".equals(name)) {
                String assignee=AgentStatusService.text(args,"userId",64);
                access.reviewers(project,List.of(assignee));
                if (!(args.get("testPlanCaseIds") instanceof List<?> ids) || ids.isEmpty() || ids.size()>100)
                    throw new MSException("AGENT_VALIDATION_ERROR");
                var selected=new TreeSet<String>();
                for(Object item:ids) if (!(item instanceof String id) || id.isBlank() || id.length()>64 || !selected.add(id))
                    throw new MSException("AGENT_VALIDATION_ERROR");
                for(String relation:selected) {
                    if (jdbc.queryForList("""
                            SELECT r.id FROM test_plan_functional_case r JOIN functional_case c ON c.id=r.functional_case_id
                            WHERE r.id=? AND r.test_plan_id=? AND c.project_id=? AND c.deleted=0 FOR UPDATE
                            """,relation,plan,project).size()!=1) throw AgentBusinessAccess.denied();
                }
                var input=new TestPlanCaseUpdateRequest();
                input.setProjectId(project);
                input.setTestPlanId(plan);
                input.setSelectIds(List.copyOf(selected));
                input.setUserId(assignee);
                cases.batchUpdateExecutor(input);
                return Map.of("testPlanId",plan,"assigned",selected.size(),"userId",assignee);
            }
            if ("test_plan.finish".equals(name) && !plans.isTestPlanCompleted(plan))
                throw new MSException("TEST_PLAN_INCOMPLETE");
            if ("test_plan.report.generate".equals(name) || "test_plan.finish".equals(name)) {
                var input=new TestPlanReportGenRequest();
                input.setProjectId(project);
                input.setTestPlanId(plan);
                input.setTriggerMode("MANUAL");
                return Map.of("testPlanId",plan,"reportId",reports.genReportByAuto(input,user));
            }
            var input=new TestPlanExecuteRequest();
            input.setExecuteId(plan);
            return Map.of("testPlanId",plan,"reportId",executions.singleExecuteTestPlan(input,IDGenerator.nextStr(),user));
        });
    }
}
