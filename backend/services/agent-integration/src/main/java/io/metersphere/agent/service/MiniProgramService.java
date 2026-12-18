package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentExecutionArtifactDTO;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
public class MiniProgramService {
    public enum Source { DEVTOOLS, CAMERA, LOCATION }
    public enum Operation { OPEN, ATTACH, CANCEL }
    public record Run(String executionId, String taskId, String name, int attempt, String status) {}
    public record Proof(String id, String step, String sha256, String purpose) {}
    public record Item(Source source, String status, String assistanceId, String artifactId, Long expiresAt) {}
    public record Review(int revision, List<Item> items, List<Proof> proofs) {}
    public record Change(String projectId, String executionId, Integer revision, String requestId,
                         Operation operation, Source source, String artifactId, boolean confirmed) {}

    private final JdbcTemplate jdbc;
    private final AgentExecutionReuseAccess access;
    private final AgentExecutionArtifactService artifacts;
    private final AgentHumanRequestService humans;

    public MiniProgramService(JdbcTemplate jdbc, AgentExecutionReuseAccess access,
                              AgentExecutionArtifactService artifacts, AgentHumanRequestService humans) {
        this.jdbc=jdbc;
        this.access=access;
        this.artifacts=artifacts;
        this.humans=humans;
    }

    private static final String RUNS = """
            SELECT a.id,t.id,t.name,a.attempt_no,a.status FROM ai_execution_attempt a
            JOIN ai_execution_task t ON t.id=a.task_id WHERE t.project_id=?
            """;

    private static void require(boolean condition) {
        if (!condition) throw new BusinessGovernanceException("MINI_REVIEW_CONFLICT",
                "运行、协助状态或证据不符合要求，请刷新并核对来源、权限及有效期");
    }

    private String authorize(String project,boolean write) {
        require(project!=null && project.matches("[A-Za-z0-9_-]{1,64}"));
        access.authorize(project,false,"AI_EXECUTION:READ",null);
        String actor=access.authorize(project,false,"AI_EVIDENCE:READ",null);
        if(write) access.authorize(project,true,"AI_EXECUTION:RUN",null);
        return actor;
    }

    public List<Run> runs(String project,int page) {
        authorize(project,false);
        require(page>=1 && page<=100000);
        return jdbc.query(RUNS+" ORDER BY a.start_time DESC,a.id DESC LIMIT 30 OFFSET ?",
                (rs,i)->new Run(rs.getString(1),rs.getString(2),rs.getString(3),rs.getInt(4),rs.getString(5)),
                project,(page-1)*30);
    }

    private String task(String project,String execution,boolean lock) {
        require(execution!=null && execution.matches("[A-Za-z0-9_-]{1,64}"));
        var result=jdbc.query(RUNS+" AND a.id=?"+(lock?" FOR UPDATE":""),
                (rs,i)->rs.getString(2),project,execution);
        if(result.size()!=1) throw AgentBusinessAccess.denied();
        return result.getFirst();
    }

    public Review review(String project,String execution) {
        String actor=authorize(project,false);
        return inspect(project,execution,task(project,execution,false),actor);
    }

    private static boolean usable(AgentExecutionArtifactDTO file,String execution,String task,long now) {
        return execution.equals(file.getExecutionId()) && task.equals(file.getTaskId())
                && "AVAILABLE".equals(file.getStatus()) && Boolean.TRUE.equals(file.getRedacted())
                && file.getSha256()!=null && file.getSha256().matches("[a-f0-9]{64}")
                && file.getContentType()!=null && Set.of("image/png","image/jpeg","image/webp").contains(file.getContentType())
                && (file.getRetentionUntil()==null || file.getRetentionUntil()>now);
    }

    private Review inspect(String project,String execution,String task,String actor) {
        long now=System.currentTimeMillis();
        var files=artifacts.list(task).stream().filter(f->usable(f,execution,task,now))
                .map(f->new Proof(f.getId(),f.getStepId(),f.getSha256(),f.getPurpose())).toList();
        var items=new EnumMap<Source,Item>(Source.class);
        for(var source:Source.values()) items.put(source,new Item(source,"MISSING",null,null,null));
        int revision=jdbc.query("""
                SELECT m.revision,m.source_type,m.operation,m.artifact_id,m.digest,m.assistance_id,
                       h.status,h.expires_at,h.assigned_to
                FROM ai_mini_assistance m LEFT JOIN ai_execution_human_request h ON h.id=m.assistance_id
                  AND h.project_id=m.project_id AND h.task_id=? AND h.request_type='MINI_ASSIST'
                WHERE m.project_id=? AND m.execution_id=? ORDER BY m.revision
                """,rs->{
            int last=0;
            while(rs.next()) {
                last=rs.getInt(1);
                Source source=Source.valueOf(rs.getString(2));
                String artifact=rs.getString(4),digest=rs.getString(5),human=rs.getString(6);
                long expiry=rs.getLong(8);
                String state=switch(Operation.valueOf(rs.getString(3))) {
                    case CANCEL -> "CANCELLED";
                    case OPEN -> "PENDING".equals(rs.getString(7)) && expiry>now
                            ? (actor.equals(rs.getString(9))?"PENDING":"ASSIGNED") : "EXPIRED";
                    case ATTACH -> files.stream().anyMatch(f->f.id.equals(artifact)&&f.sha256.equals(digest))
                            && (source==Source.DEVTOOLS || "ANSWERED".equals(rs.getString(7)))
                            ? (source==Source.DEVTOOLS?"SIMULATED":"ATTESTED") : "UNAVAILABLE";
                };
                items.put(source,new Item(source,state,human,artifact,expiry==0?null:expiry));
            }
            return last;
        },task,project,execution);
        return new Review(revision,List.copyOf(items.values()),files);
    }

    public int change(Change input) {
        String project=input.projectId,execution=input.executionId;
        String actor=authorize(project,true);
        require(input.confirmed && input.source!=null && input.operation!=null && input.revision!=null
                && input.revision>=0 && input.requestId!=null && input.requestId.matches("[A-Za-z0-9_-]{16,64}"));
        String task=task(project,execution,true);
        var replay=jdbc.query("""
                SELECT actor_id,execution_id,revision,operation,source_type,artifact_id
                FROM ai_mini_assistance WHERE project_id=? AND request_id=?
                """,(rs,i)->{
            require(actor.equals(rs.getString(1)) && execution.equals(rs.getString(2))
                    && input.revision+1==rs.getInt(3) && input.operation.name().equals(rs.getString(4))
                    && input.source.name().equals(rs.getString(5)) && Objects.equals(input.artifactId,rs.getString(6)));
            return rs.getInt(3);
        },project,input.requestId);
        if(!replay.isEmpty()) return replay.getFirst();
        var current=inspect(project,execution,task,actor);
        require(current.revision==input.revision && (input.operation==Operation.ATTACH)==(input.artifactId!=null));
        Item item=current.items.stream().filter(v->v.source==input.source).findFirst().orElseThrow();
        boolean pending="PENDING".equals(item.status);
        boolean available=Set.of("MISSING","CANCELLED","EXPIRED","UNAVAILABLE").contains(item.status);
        boolean real=input.source!=Source.DEVTOOLS;
        long now=System.currentTimeMillis();
        String human=null,digest=null;
        switch(input.operation) {
            case OPEN -> {
                require(real && available);
                String title=input.source==Source.CAMERA?"微信真机摄像头扫码":"微信真机实际定位";
                human=humans.create(task,project,"MINI_ASSIST",title,
                        "请在小程序验证页核对本次运行的授权设备、账号与脱敏证据。禁止使用模拟器、相册或模拟定位。",
                        "MEDIUM",actor,actor,now+86400000L).getId();
            }
            case CANCEL -> {
                require(real && pending);
                human=item.assistanceId;
                humans.resolveMini(task,project,human,actor,true);
            }
            case ATTACH -> {
                require(real?pending:available);
                var proof=current.proofs.stream().filter(f->f.id.equals(input.artifactId)).findFirst()
                        .orElseThrow(AgentBusinessAccess::denied);
                require(Long.valueOf(0).equals(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai_mini_assistance WHERE project_id=? AND digest=?",
                        Long.class,project,proof.sha256)));
                var response=artifacts.download(task,proof.id);
                byte[] bytes=response.getBody();
                require(response.getStatusCode().is2xxSuccessful() && bytes!=null && bytes.length>0
                        && proof.sha256.equals(DigestUtils.sha256Hex(bytes)));
                digest=proof.sha256;
                if(real) {
                    human=item.assistanceId;
                    humans.resolveMini(task,project,human,actor,false);
                }
            }
        }
        try {
            jdbc.update("""
                    INSERT INTO ai_mini_assistance
                    (project_id,execution_id,revision,actor_id,request_id,operation,source_type,assistance_id,artifact_id,digest,created_at)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?)
                    """,project,execution,current.revision+1,actor,input.requestId,input.operation.name(),
                    input.source.name(),human,input.artifactId,digest,now);
        } catch(org.springframework.dao.DuplicateKeyException conflict) {
            throw new BusinessGovernanceException("MINI_EVIDENCE_CONFLICT","证据或请求号已使用，请刷新核对",conflict);
        }
        return current.revision+1;
    }
}
