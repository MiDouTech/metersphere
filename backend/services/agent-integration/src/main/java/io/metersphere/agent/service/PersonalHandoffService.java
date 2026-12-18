package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentRunnerLeaseAssignmentDTO;
import io.metersphere.agent.dto.AgentTaskClaimRequest;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.utils.SessionUtils;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = Exception.class)
public class PersonalHandoffService {
    private final JdbcTemplate jdbc;
    private final AgentBusinessAccess access;
    private final AgentTaskExecutionApplicationService tasks;
    private final AgentExecLogService audit;
    private static final String UUID_PATTERN = "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}";
    private static final String PERSONAL = """
            t.task_origin='PERSONAL_MCP' AND t.executor_channel='EXTERNAL_MCP_AGENT'
            """;
    private static final String QUEUED = """
            t.status='QUEUED' AND t.attempt_count<t.max_attempts AND (t.timeout_at IS NULL OR t.timeout_at>?)
            """;

    public record Issue(@NotBlank @Size(max=64) String projectId, @NotBlank @Size(max=64) String taskId,
                        @Min(0) int version, @NotNull @Pattern(regexp=UUID_PATTERN) String requestId,
                        @Pattern(regexp=UUID_PATTERN) String previous) {}
    public record Cancel(@NotBlank @Size(max=64) String projectId,
                         @NotNull @Pattern(regexp=UUID_PATTERN) String reference) {}
    public record Item(String taskId, String name, int version, String status, String reference,
                       String state, long expiresAt, String capabilities) {}
    private record Entry(String reference, String project, String owner, String task, int version,
                         String previous, String state, long expiry) {}

    private String webUser(String project, String permission) {
        String user = SessionUtils.getUserId();
        if (StringUtils.isAnyBlank(user, project) || !access.userHasPermission(user, project, permission)
                || !Long.valueOf(1).equals(jdbc.queryForObject(
                "SELECT COUNT(*) FROM project WHERE id=? AND deleted=0 AND enable=1", Long.class, project))) {
            throw new MSException("请登录并确认当前项目的智能执行权限");
        }
        return user;
    }

    public List<Item> list(String project) {
        return checked("LIST", () -> {
            String user = webUser(project, PermissionConstants.AI_EXECUTION_READ);
            long now = System.currentTimeMillis();
            return jdbc.query("""
                    SELECT t.id,t.name,t.version,t.status,h.ref_id,h.state,h.expires_at,t.required_capabilities,
                           t.timeout_at,t.attempt_count,t.max_attempts,h.task_version
                    FROM ai_execution_task t LEFT JOIN ai_personal_handoff h
                      ON h.seq=(SELECT MAX(x.seq) FROM ai_personal_handoff x WHERE x.task_id=t.id)
                      AND h.project_id=t.project_id AND h.owner_id=t.create_user
                    WHERE t.project_id=? AND t.create_user=? AND
                    """ + PERSONAL + " AND (h.seq IS NOT NULL OR (" + QUEUED + ")) ORDER BY t.update_time DESC,t.id LIMIT 100",
                    (rs, i) -> {
                        long expiry = rs.getLong(7);
                        String state = rs.getString(6);
                        boolean queued = "QUEUED".equals(rs.getString(4)) && rs.getInt(10)<rs.getInt(11)
                                && (rs.getObject(9)==null || rs.getLong(9)>now);
                        if (!queued && !"CLAIMED".equals(state)) state="CLOSED";
                        else if (queued && state!=null && rs.getInt(12)!=rs.getInt(3)) state="STALE";
                        else if ("PENDING".equals(state) && expiry<=now) state="EXPIRED";
                        return new Item(rs.getString(1),rs.getString(2),rs.getInt(3),rs.getString(4),
                                rs.getString(5),state,expiry,rs.getString(8));
                    }, project,user,now);
        });
    }

    private List<Entry> entries(String where, Object... args) {
        return jdbc.query("SELECT ref_id,project_id,owner_id,task_id,task_version,previous_ref,state,expires_at "
                        + "FROM ai_personal_handoff WHERE " + where,
                (rs,i) -> new Entry(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                        rs.getInt(5),rs.getString(6),rs.getString(7),rs.getLong(8)),args);
    }

    private void lock(String project,String owner,String task,int version) {
        var ids = jdbc.queryForList("SELECT t.id FROM ai_execution_task t WHERE t.id=? AND t.project_id=? "
                + "AND t.create_user=? AND t.version=? AND " + PERSONAL + " AND " + QUEUED + " FOR UPDATE",
                String.class,task,project,owner,version,System.currentTimeMillis());
        if (!ids.equals(List.of(task))) throw conflict();
    }

    public String issue(Issue input) {
        return checked("ISSUE", () -> {
            String user=webUser(input.projectId(),PermissionConstants.AI_EXECUTION_RUN);
            lock(input.projectId(),user,input.taskId(),input.version());
            var prior=entries("owner_id=? AND request_id=? FOR UPDATE",user,input.requestId());
            if (!prior.isEmpty()) {
                var receipt=prior.getFirst();
                if (!receipt.project.equals(input.projectId()) || !receipt.task.equals(input.taskId())
                        || receipt.version!=input.version() || !Objects.equals(receipt.previous,input.previous())) throw conflict();
                return receipt.reference;
            }
            var latest=entries("task_id=? ORDER BY seq DESC LIMIT 1 FOR UPDATE",input.taskId());
            if (!Objects.equals(input.previous(),latest.isEmpty()?null:latest.getFirst().reference)) throw conflict();
            long now=System.currentTimeMillis();
            if (!latest.isEmpty() && "PENDING".equals(latest.getFirst().state)) transition(latest.getFirst(),"REPLACED");
            String ref=UUID.randomUUID().toString();
            jdbc.update("""
                    INSERT INTO ai_personal_handoff
                    (ref_id,project_id,owner_id,task_id,task_version,request_id,previous_ref,expires_at,state,changed_at)
                    VALUES (?,?,?,?,?,?,?,?,'PENDING',?)
                    """,ref,input.projectId(),user,input.taskId(),input.version(),input.requestId(),input.previous(),now+600000,now);
            audit.audit("HANDOFF_CREATED",input.taskId(),"PENDING");
            return ref;
        });
    }

    private Entry find(String reference) {
        if (reference==null || !reference.matches(UUID_PATTERN)) throw conflict();
        var items=entries("ref_id=?",reference);
        if (items.isEmpty()) throw conflict();
        return items.getFirst();
    }

    private void transition(Entry e,String state) {
        long now=System.currentTimeMillis();
        if (jdbc.update("UPDATE ai_personal_handoff SET state=?,changed_at=? WHERE ref_id=? AND state='PENDING'"
                + " AND (? <> 'CLAIMED' OR expires_at>?)",state,now,e.reference,state,now)!=1) throw conflict();
    }

    public boolean cancel(Cancel request) {
        return checked("CANCEL", () -> {
            String user=webUser(request.projectId(),PermissionConstants.AI_EXECUTION_RUN);
            Entry e=find(request.reference());
            if (!e.project.equals(request.projectId()) || !e.owner.equals(user)) throw conflict();
            if ("CANCELLED".equals(e.state)) return true;
            transition(e,"CANCELLED");
            audit.audit("HANDOFF_CANCELLED",e.task,"CANCELLED");
            return true;
        });
    }

    public AgentRunnerLeaseAssignmentDTO claim(String reference,List<String> capabilities) {
        return checked("CLAIM", () -> {
            Entry e=find(reference);
            String actor=access.project(e.project,PermissionConstants.AI_EXECUTION_RUN,true);
            if (!e.owner.equals(actor) || !"PENDING".equals(e.state) || e.expiry<=System.currentTimeMillis()) throw conflict();
            lock(e.project,actor,e.task,e.version);
            transition(e,"CLAIMED");
            AgentTaskClaimRequest request=new AgentTaskClaimRequest();
            request.setTaskId(e.task);
            request.setProjectId(e.project);
            request.setCapabilities(capabilities);
            var result=tasks.claim(request);
            if (result==null) throw new MSException("任务不可领取，请核对任务状态与所需能力");
            audit.audit("HANDOFF_CLAIMED",e.task,"CLAIMED");
            return result;
        });
    }

    private static MSException conflict() {
        return new MSException("交接不可用或任务状态已变化，请刷新后核对本人任务");
    }

    private <T> T checked(String stage,Supplier<T> action) {
        try {
            return action.get();
        } catch (RuntimeException failure) {
            DataAssetDiagnostics.failure(getClass(),failure instanceof MSException?"HANDOFF_REJECTED":"HANDOFF_ERROR",null,stage,failure);
            if (failure instanceof MSException) throw failure;
            throw new MSException("交接服务暂时不可用，请刷新核对状态后重试");
        }
    }
}
