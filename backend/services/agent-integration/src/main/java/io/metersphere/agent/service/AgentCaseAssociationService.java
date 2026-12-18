package io.metersphere.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.dto.AgentCaseReviewAssociateRequest;
import io.metersphere.agent.dto.AgentTestPlanAssociateRequest;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import java.util.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The manifest commits first. Each item and its receipt share a separate transaction. */
@Service
public class AgentCaseAssociationService {
    private static final String BATCH="case_association.batch", ITEM="case_association.item";
    private static final ObjectMapper JSON=new ObjectMapper();
    private final JdbcTemplate jdbc;
    private final AgentBusinessAccess access;
    private final AgentOperationExecutor operations;
    private final AgentTestPlanWriteService plans;
    private final AgentCaseReviewWriteService reviews;
    private final AgentMcpMaintenanceService maintenance;

    public AgentCaseAssociationService(JdbcTemplate jdbc,AgentBusinessAccess access,AgentOperationExecutor operations,
            AgentTestPlanWriteService plans,AgentCaseReviewWriteService reviews,AgentMcpMaintenanceService maintenance) {
        this.jdbc=jdbc;
        this.access=access;
        this.operations=operations;
        this.plans=plans;
        this.reviews=reviews;
        this.maintenance=maintenance;
    }

    public record Target(String projectId,String targetType,String targetId,List<String> caseIds,List<String> reviewers) {
        boolean plan() { return "PLAN".equals(targetType); }
    }
    public record Snapshot(Target target,long targetVersion,List<CaseState> cases) {}
    public record CaseState(String caseId,Long version,List<String> relationIds) {}
    public record Receipt(String caseId,String status,List<String> relationIds,long targetVersion) {}

    private static void check(boolean valid) {
        if(!valid) throw new MSException("AGENT_VALIDATION_ERROR");
    }

    private static String key(Map<String,Object> args) {
        String key=AgentStatusService.text(args,"requestId",128);
        check(key.matches("[A-Za-z0-9_.:-]{1,128}"));
        return key;
    }

    private static List<String> ids(Object values) {
        check(values instanceof List<?>);
        List<?> list=(List<?>)values;
        check(!list.isEmpty() && list.size()<=50 && list.stream().distinct().count()==list.size());
        return list.stream().map(v->{
            check(v instanceof String id && id.matches("[A-Za-z0-9_.:-]{1,64}"));
            return (String)v;
        }).toList();
    }

    private static Target target(Map<String,Object> args) {
        String type=AgentStatusService.text(args,"targetType",8);
        check("REVIEW".equals(type) || ("PLAN".equals(type) && !args.containsKey("reviewers")));
        return new Target(AgentStatusService.text(args,"projectId",64),type,AgentStatusService.text(args,"targetId",64),
                ids(args.get("caseIds")),args.containsKey("reviewers")?ids(args.get("reviewers")):List.of());
    }

    private long authorize(Target t,boolean write,boolean lock) {
        access.project(t.projectId,PermissionConstants.FUNCTIONAL_CASE_READ,false);
        access.project(t.projectId,t.plan()?PermissionConstants.TEST_PLAN_READ:PermissionConstants.CASE_REVIEW_READ,false);
        if(write) {
            access.project(t.projectId,t.plan()?PermissionConstants.TEST_PLAN_READ_ASSOCIATION:PermissionConstants.CASE_REVIEW_RELEVANCE,true);
            if(!t.reviewers.isEmpty()) access.reviewers(t.projectId,t.reviewers);
        }
        String sql=t.plan()?"SELECT update_time FROM test_plan WHERE type='TEST_PLAN' AND ":"SELECT update_time FROM case_review WHERE ";
        var rows=jdbc.queryForList(sql+"id=? AND project_id=?"+(lock?" FOR UPDATE":""),Long.class,t.targetId,t.projectId);
        if(rows.size()!=1 || rows.getFirst()==null) throw AgentBusinessAccess.denied();
        return rows.getFirst();
    }

    private CaseState state(Target t,String caseId,boolean lock) {
        var versions=jdbc.queryForList("SELECT update_time FROM functional_case WHERE project_id=? AND id=? AND deleted=0"
                +(lock?" FOR UPDATE":""),Long.class,t.projectId,caseId);
        if(versions.size()!=1 || versions.getFirst()==null) return new CaseState(caseId,null,List.of());
        String sql=t.plan()?"SELECT id FROM plan_functional_case_effective WHERE test_plan_id=? AND functional_case_id=?"
                :"SELECT id FROM case_review_functional_case WHERE review_id=? AND case_id=?";
        return new CaseState(caseId,versions.getFirst(),jdbc.queryForList(sql+" ORDER BY id",String.class,t.targetId,caseId));
    }

    private Snapshot snapshot(Target t) {
        long revision=authorize(t,true,false);
        return new Snapshot(t,revision,t.caseIds.stream().map(id->state(t,id,false)).toList());
    }

    public Map<String,Object> preview(Map<String,Object> args) {
        var snap=snapshot(target(args));
        return Map.of("snapshot",snap,"revision",operations.hash(snap));
    }

    private static String itemKey(String requestId,String caseId) {
        return DigestUtils.sha256Hex(requestId+"\n"+caseId);
    }

    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public Map<String,Object> submit(Map<String,Object> args) {
        String request=key(args);
        Target t=target(args);
        String revision=AgentStatusService.text(args,"revision",64);
        check(Boolean.TRUE.equals(args.get("confirm")) && revision.matches("[a-f0-9]{64}"));
        var snap=operations.execute(BATCH,request,Map.of("target",t,"revision",revision),Snapshot.class,
                ()->authorize(t,true,false),()->{
                    var current=snapshot(t);
                    if(!revision.equals(operations.hash(current))) throw new MSException("IDEMPOTENCY_CONFLICT");
                    return current;
                });
        long expected=snap.targetVersion;
        for(var item:snap.cases) {
            long version=expected;
            String id=itemKey(request,item.caseId);
            var fingerprint=Map.of("revision",revision,"caseId",item.caseId);
            Runnable guard=()->authorize(t,true,false);
            Receipt result;
            try {
                result=operations.execute(ITEM,id,fingerprint,Receipt.class,guard,()->apply(t,item,version,id));
            } catch(MSException rejected) {
                String code=ExecutionFlowDiagnostics.classification(rejected);
                DataAssetDiagnostics.failure(getClass(),code,request,"CASE_ASSOCIATION",rejected);
                if(Set.of("REQUEST_IN_PROGRESS","IDEMPOTENCY_CONFLICT","IDEMPOTENCY_LEGACY_RECONCILIATION_REQUIRED")
                        .contains(Objects.toString(rejected.getMessage(),""))) throw rejected;
                // The business transaction rolled back. Recheck access and persist only the safe outcome.
                result=operations.execute(ITEM,id,fingerprint,Receipt.class,guard,
                        ()->new Receipt(item.caseId,"REJECTED",List.of(),version));
            }
            expected=result.targetVersion;
        }
        return report(snap,request);
    }

    private Receipt apply(Target t,CaseState item,long version,String id) {
        long actual=authorize(t,true,true);
        if(actual!=version) return new Receipt(item.caseId,"STALE_TARGET",List.of(),version);
        CaseState current=state(t,item.caseId,true);
        if(current.version==null) return new Receipt(item.caseId,"UNAVAILABLE",List.of(),version);
        if(!current.equals(item)) return new Receipt(item.caseId,"STALE_CASE",List.of(),version);
        if(!current.relationIds.isEmpty()) return new Receipt(item.caseId,"ALREADY_LINKED",current.relationIds,version);
        if(t.plan()) {
            maintenance.lockEditablePlan(t.projectId,t.targetId,PermissionConstants.TEST_PLAN_READ_ASSOCIATION);
            var request=new AgentTestPlanAssociateRequest();
            request.setProjectId(t.projectId);
            request.setTestPlanId(t.targetId);
            request.setRequestId("assoc:"+id);
            request.setCaseIds(List.of(item.caseId));
            plans.associate(request);
        } else {
            var request=new AgentCaseReviewAssociateRequest();
            request.setProjectId(t.projectId);
            request.setReviewId(t.targetId);
            request.setRequestId("assoc:"+id);
            request.setCaseIds(List.of(item.caseId));
            request.setReviewers(t.reviewers);
            reviews.associate(request);
        }
        var after=state(t,item.caseId,false);
        if(after.relationIds.isEmpty()) throw new MSException("AGENT_VALIDATION_ERROR");
        return new Receipt(item.caseId,"LINKED",after.relationIds,authorize(t,true,false));
    }

    public Map<String,Object> receipt(Map<String,Object> args) {
        String project=AgentStatusService.text(args,"projectId",64),request=key(args);
        access.project(project,PermissionConstants.FUNCTIONAL_CASE_READ,false);
        var token=AgentTokenContext.get();
        if(token==null) throw AgentBusinessAccess.denied();
        var rows=jdbc.queryForList("""
                SELECT response_json FROM agent_idempotency_record WHERE token_id=? AND tool_name=? AND request_id=?
                AND status='SUCCEEDED' AND hash_version='canonical-v1' AND identity_version='binary-v2'
                """,String.class,token.getId(),BATCH,request);
        if(rows.size()!=1) throw AgentBusinessAccess.denied();
        Snapshot snap;
        try { snap=JSON.readValue(rows.getFirst(),Snapshot.class); }
        catch(Exception invalid) { throw new MSException("IDEMPOTENCY_LEGACY_RECONCILIATION_REQUIRED"); }
        if(!project.equals(snap.target.projectId)) throw AgentBusinessAccess.denied();
        return report(snap,request);
    }

    private Map<String,Object> report(Snapshot snap,String request) {
        Target t=snap.target;
        authorize(t,false,false);
        String revision=operations.hash(snap);
        List<Map<String,Object>> items=new ArrayList<>();
        int pending=0,failed=0;
        for(var item:snap.cases) {
            var receipt=operations.completed(ITEM,itemKey(request,item.caseId),Map.of("revision",revision,"caseId",item.caseId),
                    Receipt.class,()->authorize(t,false,false));
            var now=state(t,item.caseId,false);
            String status=receipt.map(Receipt::status).orElse("PENDING");
            if(receipt.isEmpty()) pending++;
            else if(!Set.of("LINKED","ALREADY_LINKED").contains(status)) failed++;
            items.add(Map.of("caseId",item.caseId,"status",status,"relationIds",receipt.map(Receipt::relationIds).orElse(List.of()),
                    "currentRelationIds",now.relationIds,"available",now.version!=null));
        }
        return Map.of("requestId",request,"projectId",t.projectId,"targetType",t.targetType,"targetId",t.targetId,
                "revision",revision,"pending",pending,"failed",failed,"items",items);
    }
}
