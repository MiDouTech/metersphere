package io.metersphere.agent.service;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import jakarta.annotation.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class AgentStatusService {
    public static final List<String> STATUSES = List.of("PENDING","SUCCESS","ERROR","BLOCKED","SKIP");
    @Resource private AgentBusinessAccess access;
    @Resource private AgentOperationExecutor operations;
    @Resource private AgentMcpMaintenanceService plans;
    @Resource private AgentDirectExecutionService execution;
    @Resource private JdbcTemplate jdbc;

    public record Target(String id, String plan, String relation) {}
    public record Row(Target target, String status, long time, String user, String revision) {}

    static String text(Map<?,?> args, String key, int max) {
        if (!(args.get(key) instanceof String value) || value.isBlank() || value.length()>max
                || !value.equals(value.strip())) throw new MSException("AGENT_VALIDATION_ERROR");
        return value;
    }

    static List<Target> targets(String action, Map<String,Object> args) {
        Object raw = switch (action) {
            case "preview","batch_update" -> args.get("targets");
            case "update","history" -> List.of(args);
            default -> throw new MSException("AGENT_VALIDATION_ERROR");
        };
        if (!(raw instanceof List<?> items) || items.isEmpty() || items.size()>50) throw new MSException("AGENT_VALIDATION_ERROR");
        List<Target> result = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?,?> m) || m.containsKey("testPlanId") != m.containsKey("testPlanCaseId"))
                throw new MSException("AGENT_VALIDATION_ERROR");
            boolean plan = m.containsKey("testPlanId");
            Target target = new Target(text(m,"caseId",64),plan?text(m,"testPlanId",64):"",plan?text(m,"testPlanCaseId",64):"");
            if (result.stream().anyMatch(other -> other.id.equals(target.id) &&
                    (other.plan.isEmpty() || !plan || other.relation.equals(target.relation))))
                throw new MSException("AGENT_VALIDATION_ERROR");
            result.add(target);
        }
        return result;
    }

    private void authorize(String project, List<Target> targets, boolean write) {
        for (Target target : targets) {
            access.caseProject(target.id,project,write?"FUNCTIONAL_CASE:READ+UPDATE":"FUNCTIONAL_CASE:READ",
                    write,write?AgentTokenScope.FUNCTIONAL_SUBMIT:AgentTokenScope.FUNCTIONAL_READ);
            if (!target.plan.isEmpty()) {
                access.plan(project,target.plan);
                if (write) access.project(project,PermissionConstants.TEST_PLAN_READ_EXECUTE,true,AgentTokenScope.FUNCTIONAL_SUBMIT);
                Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM test_plan_functional_case WHERE id=? AND test_plan_id=? AND functional_case_id=?",
                        Integer.class,target.relation,target.plan,target.id);
                if (!Integer.valueOf(1).equals(count)) throw new MSException("RESOURCE_NOT_FOUND");
            }
        }
    }

    public Object run(String action, Map<String,Object> args) {
        String project = text(args,"projectId",64);
        List<Target> targets = targets(action,args);
        boolean history = action.equals("history");
        authorize(project,targets,!history);
        if (history) {
            Target target = targets.getFirst();
            if (!(args.getOrDefault("page",1) instanceof Number page) || page.doubleValue()!=page.intValue()
                    || page.intValue()<1 || page.intValue()>10000) throw new MSException("AGENT_VALIDATION_ERROR");
            return jdbc.queryForList("""
                    SELECT before_status AS beforeStatus, after_status AS afterStatus, operator_id AS operatorId,
                           reason, changed_at AS changedAt, operation_id AS operationId
                    FROM agent_manual_status_history WHERE project_id=? AND case_id=? AND plan_id=? AND relation_id=?
                    ORDER BY changed_at DESC,id DESC LIMIT 20 OFFSET ?
                    """,project,target.id,target.plan,target.relation,(page.intValue()-1)*20);
        }
        String status = text(args,"status",16);
        if (!STATUSES.contains(status)) throw new MSException("AGENT_VALIDATION_ERROR");
        if (action.equals("preview")) return apply(project,targets,status,args,false);
        if (!Boolean.TRUE.equals(args.get("confirm"))) throw new MSException("AGENT_VALIDATION_ERROR");
        text(args,"reason",500);
        String request = text(args,"requestId",128);
        if (!request.matches("[A-Za-z0-9_.:-]+")) throw new MSException("AGENT_VALIDATION_ERROR");
        execution.assertWritesEnabled();
        return operations.execute("functional.case.status."+action,request,args,Map.class,
                () -> authorize(project,targets,true), () -> apply(project,targets,status,args,true));
    }

    private Map<String,Object> apply(String project,List<Target> targets,String status,Map<String,Object> args,boolean write) {
        List<Row> rows = new ArrayList<>();
        String lock = write?" FOR UPDATE":"";
        for (Target target : targets.stream().sorted(Comparator.comparing(Target::id).thenComparing(Target::relation)).toList()) {
            var cases = jdbc.query("SELECT last_execute_result,last_execute_time,last_execute_user,update_time FROM functional_case WHERE id=? AND project_id=? AND deleted=0 AND latest=1"+lock,
                    (rs,i) -> new Row(target,normalize(rs.getString(1)),rs.getLong(2),rs.getString(3),rs.getString(4)),target.id,project);
            if (cases.size()!=1) throw new MSException("RESOURCE_NOT_FOUND");
            boolean library = target.plan.isEmpty();
            if (library) rows.add(cases.getFirst());
            var linked = jdbc.query("""
                    SELECT r.id,r.test_plan_id,r.last_exec_result,r.last_exec_time,r.execute_user,CONCAT(p.status,COALESCE(r.status_source,''))
                    FROM plan_functional_case_effective r JOIN test_plan p ON p.id=r.test_plan_id
                    WHERE r.functional_case_id=? AND p.status<>'ARCHIVED'
                    """ + (library?"":" AND r.test_plan_id=? AND r.id=?") + " ORDER BY r.id"+lock,
                    (rs,i) -> new Row(new Target(target.id,rs.getString(2),rs.getString(1)),normalize(rs.getString(3)),
                            rs.getLong(4),rs.getString(5),rs.getString(6)),
                    library?new Object[]{target.id}:new Object[]{target.id,target.plan,target.relation});
            if (!library && linked.size()!=1) throw new MSException("RESOURCE_NOT_FOUND");
            for (Row row : linked) {
                access.plan(project,row.target.plan);
                access.project(project,PermissionConstants.TEST_PLAN_READ_EXECUTE,true,AgentTokenScope.FUNCTIONAL_SUBMIT);
                if (write) plans.lockEditablePlan(project,row.target.plan,PermissionConstants.TEST_PLAN_READ_EXECUTE);
            }
            rows.addAll(linked);
        }
        String version = operations.hash(List.of(project,AgentTokenContext.get().getUserId(),targets,status,rows));
        if (!write) return Map.of("statusVersion",version,"affected",rows,"status",status);
        if (!version.equals(text(args,"expectedStatusVersion",64))) throw new MSException("VERSION_CONFLICT");
        String operator = AgentTokenContext.get().getUserId();
        String operation = UUID.randomUUID().toString();
        var changes = new ArrayList<Map<String,String>>();
        int changed = 0;
        for (Row row : rows) {
            if (status.equals(row.status)) continue;
            Target target = row.target;
            long now = Math.max(System.currentTimeMillis(),row.time+1);
            boolean reset = status.equals("PENDING");
            Long time = reset?null:now;
            String user = reset?null:operator;
            if (target.plan.isEmpty()) {
                jdbc.update("UPDATE functional_case SET last_execute_result=?,last_execute_time=?,last_execute_user=?,update_time=GREATEST(COALESCE(update_time,0)+1,?) WHERE id=? AND project_id=?",
                        status,time,user,now,target.id,project);
                jdbc.update("""
                        INSERT INTO agent_case_current_execution(case_id,submission_id,execute_time) VALUES (?,'',?)
                        ON DUPLICATE KEY UPDATE submission_id='',execute_time=VALUES(execute_time)
                        """,target.id,now);
            } else {
                jdbc.update("UPDATE test_plan_functional_case SET last_exec_result=?,last_exec_time=? WHERE id=? AND test_plan_id=? AND functional_case_id=?",
                        status,time,target.relation,target.plan,target.id);
            }
            jdbc.update("""
                    INSERT INTO agent_manual_status_current
                    (case_id,relation_id,source_time,source_result,target_time,target_result,operation_id)
                    SELECT id,?,last_execute_time,last_execute_result,?,?,? FROM functional_case WHERE id=?
                    ON DUPLICATE KEY UPDATE source_time=VALUES(source_time),source_result=VALUES(source_result),
                        target_time=VALUES(target_time),target_result=VALUES(target_result),operation_id=VALUES(operation_id)
                    """,target.relation,time,status,operation,target.id);
            jdbc.update("""
                    INSERT INTO agent_manual_status_history
                    (id,project_id,case_id,plan_id,relation_id,before_status,after_status,operator_id,operation_id,reason,changed_at)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?)
                    """,UUID.randomUUID().toString(),project,target.id,target.plan,target.relation,row.status,status,
                    operator,operation,args.get("reason"),now);
            changes.add(Map.of("caseId",target.id,"testPlanCaseId",target.relation,"beforeStatus",row.status,"afterStatus",status));
            changed++;
        }
        return Map.of("operationId",operation,"projectId",project,"caseIds",targets.stream().map(Target::id).toList(),
                "status",status,"changed",changed,"changes",changes,"source","MANUAL_ADJUSTMENT");
    }

    static String normalize(String value) {
        return value==null || value.isBlank() || value.equals("UN_EXECUTED") ? "PENDING" : value;
    }
}
