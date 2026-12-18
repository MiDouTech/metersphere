package io.metersphere.agent.service;

import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.sdk.util.JSON;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Frequent durable progress does not create a pause checkpoint or release a task lease. */
@Service
@Transactional(rollbackFor=Exception.class)
public class AgentExecutionProgressService {
    private final JdbcTemplate jdbc;
    private final AgentExecutionPackageService packages;
    private final ExternalExecutorService external;
    private final AgentTaskClaimService tasks;
    public AgentExecutionProgressService(JdbcTemplate jdbc,AgentExecutionPackageService packages,ExternalExecutorService external,AgentTaskClaimService tasks){
        this.jdbc=jdbc;this.packages=packages;this.external=external;this.tasks=tasks;
    }
    @SuppressWarnings("unchecked")
    public Map<String,Object> save(Map<String,Object> args){
        String actor=authorize(args,true),project=text(args,"projectId"),type=text(args,"sourceType"),source=text(args,"sourceId");
        jdbc.queryForList("SELECT id FROM project WHERE id=? FOR UPDATE",project);
        if("EXTERNAL_SESSION".equals(type))requireOwner(args,actor);
        var prior=packages.receipt(project,actor,"progress_save",args);if(prior!=null)return prior;
        if(!(args.get("state") instanceof Map<?,?>))throw AgentExecutionPackageService.invalid("缺少恢复状态");
        var incoming=(Map<String,Object>)args.get("state");if(io.metersphere.agent.security.BusinessAssetSafety.secretPath(incoming).isPresent()||AgentExecutionPackageService.canonical(incoming).length()>200000)throw AgentExecutionPackageService.invalid("恢复摘要包含受限内容或过大");
        var rows=jdbc.queryForList("SELECT id,revision,state_json,update_time FROM ai_execution_reuse_progress WHERE project_id=? AND source_type=? AND source_id=? FOR UPDATE",project,type,source);
        int revision=rows.isEmpty()?0:((Number)rows.getFirst().get("revision")).intValue();
        if(!(args.get("expectedRevision") instanceof Number expected) || expected.doubleValue()!=revision)throw AgentExecutionPackageService.conflict();
        var state=ExecutionCompositionProgressGuard.merge(jdbc,incoming,rows.isEmpty()?null:rows.getFirst(),type,source,revision);
        if(io.metersphere.agent.security.BusinessAssetSafety.secretPath(state).isPresent())throw AgentExecutionPackageService.invalid("恢复状态不能包含凭据实际值或登录态");
        var pending=AgentExecutionReuseContract.pendingReconciliation(state);
        String serialized=AgentExecutionPackageService.canonical(state);
        if(serialized.length()>200000)throw AgentExecutionPackageService.invalid("恢复摘要过大，请使用事件或证据引用");
        String id=rows.isEmpty()?UUID.randomUUID().toString():(String)rows.getFirst().get("id");
        long now=System.currentTimeMillis();
        if(rows.isEmpty())jdbc.update("INSERT INTO ai_execution_reuse_progress(id,project_id,source_type,source_id,revision,state_json,actor_id,update_time) VALUES (?,?,?,?,1,?,?,?)",id,project,type,source,serialized,actor,now);
        else jdbc.update("UPDATE ai_execution_reuse_progress SET revision=revision+1,state_json=?,actor_id=?,update_time=? WHERE id=? AND revision=?",serialized,actor,now,id,revision);
        jdbc.update("INSERT INTO ai_execution_progress_event(progress_id,revision,request_id,state_hash,state_json,actor_id,create_time) VALUES (?,?,?,?,?,?,?)",id,revision+1,text(args,"requestId"),org.apache.commons.codec.digest.DigestUtils.sha256Hex(serialized),serialized,actor,now);
        var result=Map.<String,Object>of("progressId",id,"revision",revision+1,"requiresReconciliation",pending);
        packages.saveReceipt(project,actor,"progress_save",args,result);return result;
    }
    public Map<String,Object> get(Map<String,Object> args){
        authorize(args,false);
        var rows=jdbc.queryForList("SELECT id,revision,state_json,update_time FROM ai_execution_reuse_progress WHERE project_id=? AND source_type=? AND source_id=?",text(args,"projectId"),text(args,"sourceType"),text(args,"sourceId"));
        if(rows.isEmpty())return Map.of("revision",0,"state",Map.of(),"requiresReconciliation",List.of());
        var row=rows.getFirst();var state=JSON.parseObject((String)row.get("state_json"),Map.class);
        return Map.of("progressId",row.get("id"),"revision",row.get("revision"),"state",state,"updateTime",row.get("update_time"),"requiresReconciliation",AgentExecutionReuseContract.pendingReconciliation(state));
    }
    public List<Map<String,Object>> events(Map<String,Object> args){
        authorize(args,false);
        int after=args.get("afterRevision") instanceof Number n?n.intValue():0;
        if(after<0)throw AgentExecutionPackageService.invalid("事件分页版本无效");
        return jdbc.queryForList("SELECT e.revision,e.state_hash AS stateHash,e.create_time AS createTime FROM ai_execution_progress_event e JOIN ai_execution_reuse_progress p ON p.id=e.progress_id WHERE p.project_id=? AND p.source_type=? AND p.source_id=? AND e.revision>? ORDER BY e.revision LIMIT 100",text(args,"projectId"),text(args,"sourceType"),text(args,"sourceId"),after);
    }
    public Map<String,Object> claim(Map<String,Object> args){
        String actor=authorize(args,true),project=text(args,"projectId"),source=text(args,"sourceId");
        if(!"EXTERNAL_SESSION".equals(text(args,"sourceType")))throw AgentExecutionPackageService.invalid("个人任务请使用已有任务领取协议");
        String owner=ownerHash(args);long now=System.currentTimeMillis(),expires=now+120000;
        jdbc.queryForList("SELECT id FROM project WHERE id=? FOR UPDATE",project);
        var rows=jdbc.queryForList("SELECT owner_hash,actor_id,expire_time FROM ai_execution_progress_owner WHERE project_id=? AND source_id=? FOR UPDATE",project,source);
        if(!rows.isEmpty() && ((Number)rows.getFirst().get("expire_time")).longValue()>now && (!owner.equals(rows.getFirst().get("owner_hash")) || !actor.equals(rows.getFirst().get("actor_id"))))throw AgentExecutionPackageService.conflict();
        if(rows.isEmpty())jdbc.update("INSERT INTO ai_execution_progress_owner(project_id,source_id,owner_hash,actor_id,expire_time) VALUES (?,?,?,?,?)",project,source,owner,actor,expires);
        else jdbc.update("UPDATE ai_execution_progress_owner SET owner_hash=?,actor_id=?,expire_time=? WHERE project_id=? AND source_id=?",owner,actor,expires,project,source);
        return Map.of("sourceId",source,"expireTime",expires);
    }
    public Map<String,Object> release(Map<String,Object> args){
        String actor=authorize(args,true);requireOwner(args,actor);
        jdbc.update("UPDATE ai_execution_progress_owner SET expire_time=0 WHERE project_id=? AND source_id=? AND owner_hash=?",text(args,"projectId"),text(args,"sourceId"),ownerHash(args));
        return Map.of("sourceId",text(args,"sourceId"),"released",true);
    }
    private void requireOwner(Map<String,Object> args,String actor){
        var rows=jdbc.queryForList("SELECT owner_hash,actor_id,expire_time FROM ai_execution_progress_owner WHERE project_id=? AND source_id=? FOR UPDATE",text(args,"projectId"),text(args,"sourceId"));
        if(rows.size()!=1 || !ownerHash(args).equals(rows.getFirst().get("owner_hash")) || !actor.equals(rows.getFirst().get("actor_id")) || ((Number)rows.getFirst().get("expire_time")).longValue()<=System.currentTimeMillis())throw AgentExecutionPackageService.invalid("恢复所有权无效或过期，请先领取当前会话");
    }
    private String ownerHash(Map<String,Object> args){
        String key=text(args,"ownerKey");if(key.length()<32 || key.length()>128)throw AgentExecutionPackageService.invalid("恢复所有者标识长度无效");return org.apache.commons.codec.digest.DigestUtils.sha256Hex(key);
    }
    private String authorize(Map<String,Object> args,boolean write){
        String project=text(args,"projectId"),source=text(args,"sourceId"),type=text(args,"sourceType");
        if("EXTERNAL_SESSION".equals(type)){
            external.requireSession(project,source,write);
            if(write){
                var runs=jdbc.queryForList("SELECT phase FROM agent_run_lifecycle WHERE session_id=? FOR UPDATE",source);
                if(!runs.isEmpty() && "TERMINAL".equals(runs.getFirst().get("phase")))throw AgentExecutionPackageService.invalid("运行已结束，恢复状态保持只读");
            }
            return packages.authorize(project,write,write?"AI_EXECUTION:RUN":"AI_EXECUTION:READ");
        }
        if(!"TASK".equals(type))throw AgentExecutionPackageService.invalid("不支持该进度来源");
        String actor=packages.authorize(project,write,write?"AI_EXECUTION:RUN":"AI_EXECUTION:READ");
        if (!write && AgentTokenContext.get() == null) {
            // Browser session reads use the authenticated principal, never a caller-supplied owner.
            var owned = jdbc.query("""
                    SELECT id, project_id, create_user FROM ai_execution_task
                    WHERE id=? AND project_id=? AND create_user=?
                      AND task_origin='PERSONAL_MCP' AND executor_channel='EXTERNAL_MCP_AGENT'
                    """, (rs, i) -> source.equals(rs.getString(1)) && project.equals(rs.getString(2))
                            && actor.equals(rs.getString(3)), source, project, actor);
            if (owned.size()!=1 || !owned.getFirst()) throw AgentBusinessAccess.denied();
            return actor;
        }
        var task=tasks.getPersonalTask(source);
        if(!project.equals(task.getProjectId()))throw AgentBusinessAccess.denied();
        if(write){String lease=text(args,"leaseId");if(!lease.equals(task.getRunnerLeaseId()))throw AgentBusinessAccess.denied();tasks.control(source,lease,text(args,"leaseToken"));}
        return actor;
    }
    private static String text(Map<String,Object> args,String key){return AgentExecutionPackageService.text(args,key);}
}
