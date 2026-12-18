package io.metersphere.agent.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.service.WhiteboxAnalyzer.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WhiteboxService {
    private final JdbcTemplate jdbc;
    private final AgentExecutionReuseAccess access;
    private final ObjectMapper json = new ObjectMapper();

    public WhiteboxService(JdbcTemplate jdbc, AgentExecutionReuseAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    private void read(String project) {
        WhiteboxAnalyzer.require(project != null && project.matches("[a-zA-Z0-9_-]{1,64}"));
        access.authorize(project, false, "AI_EXECUTION:READ", null);
    }

    public record Summary(String requestId, String build, long createdAt) {}

    public List<Summary> history(String project, int page) {
        read(project);
        WhiteboxAnalyzer.require(page >= 1 && page <= 100000);
        return jdbc.query("""
                SELECT request_id, build_id, created_at FROM agent_whitebox_report
                WHERE project_id=? ORDER BY created_at DESC, request_id DESC LIMIT 20 OFFSET ?
                """, (rs, i) -> new Summary(rs.getString(1),rs.getString(2),rs.getLong(3)),project,(page-1)*20);
    }

    public Report detail(String project, String id) {
        read(project);
        return lookup(project, id, null, null);
    }

    private Report lookup(String project, String id, String actor, String fingerprint) {
        return jdbc.query("""
                SELECT actor_id, fingerprint, report_json FROM agent_whitebox_report
                WHERE project_id=? AND request_id=?
                """, rs -> {
            if (!rs.next()) throw new BusinessGovernanceException("WHITEBOX_NOT_ACCESSIBLE","报告不存在或无权访问");
            if (actor != null && (!actor.equals(rs.getString(1)) || !fingerprint.equals(rs.getString(2))))
                throw new BusinessGovernanceException("WHITEBOX_REQUEST_CONFLICT","请求号已使用，请核对导入历史");
            try {
                return json.readValue(rs.getString(3),Report.class);
            } catch (JsonProcessingException error) {
                throw new BusinessGovernanceException("FLOW_STORAGE_UNAVAILABLE","报告读取失败，请联系管理员",error);
            }
        },project,id);
    }

    @Transactional
    public Report receive(Request request) {
        String project = request.projectId();
        read(project);
        String actor = access.authorize(project,true,"AI_EXECUTION:RUN",null);
        WhiteboxAnalyzer.require(request.requestId() != null && request.requestId().matches("[a-zA-Z0-9_-]{1,64}"));
        Report report = WhiteboxAnalyzer.analyze(request);
        try {
            String fingerprint = WhiteboxAnalyzer.digest(json.writeValueAsString(request));
            jdbc.update("""
                    INSERT INTO agent_whitebox_report
                    (project_id,request_id,actor_id,fingerprint,build_id,created_at,report_json)
                    VALUES (?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE request_id=request_id
                    """,project,request.requestId(),actor,fingerprint,request.build(),System.currentTimeMillis(),
                    json.writeValueAsString(report));
            return lookup(project,request.requestId(),actor,fingerprint);
        } catch (JsonProcessingException error) {
            throw new BusinessGovernanceException("WHITEBOX_INVALID","报告内容无法处理，请核对输入格式",error);
        }
    }
}
