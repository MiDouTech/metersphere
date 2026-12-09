package io.metersphere.agent.service;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Scheduling only; called inside the lifecycle transaction after ownership locks. */
public final class AgentRunKnowledgeJobService {
  private final JdbcTemplate jdbc;
  private static final long LEASE_MS = 120000;
  private static final int MAX_ATTEMPTS = 5;

  public AgentRunKnowledgeJobService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void enqueueIfRequired(String project, String session, long now) {
    if (jdbc.queryForList(
            "SELECT session_id FROM agent_run_knowledge_job WHERE session_id=? FOR UPDATE", session)
        .isEmpty())
      jdbc.update(
          "INSERT INTO agent_run_knowledge_job(session_id,project_id,state,create_time,update_time)"
              + " VALUES(?,?,'PENDING',?,?)",
          session,
          project,
          now,
          now);
  }

  public Map<String, Object> status(String session) {
    var rows =
        jdbc.queryForList(
            "SELECT state,revision,attempts,next_retry_at AS nextRetryAt,lease_expires_at AS"
                + " leaseExpiresAt,last_error_category AS errorCategory,last_failure_stage AS"
                + " failureStage FROM agent_run_knowledge_job WHERE session_id=?",
            session);
    return rows.isEmpty() ? Map.of() : projectStatus(rows.getFirst());
  }

  public Map<String, Map<String, Object>> statuses(Collection<String> sessions) {
    var result = new HashMap<String, Map<String, Object>>();
    if (sessions.isEmpty()) return result;
    String marks = String.join(",", Collections.nCopies(sessions.size(), "?"));
    for (var row :
        jdbc.queryForList(
            "SELECT session_id,state,revision,attempts,next_retry_at AS"
                + " nextRetryAt,lease_expires_at AS leaseExpiresAt,last_error_category AS"
                + " errorCategory,last_failure_stage AS failureStage FROM agent_run_knowledge_job"
                + " WHERE session_id IN ("
                + marks
                + ")",
            sessions.toArray()))
      result.put(String.valueOf(row.get("session_id")), projectStatus(row));
    return result;
  }

  private Map<String, Object> projectStatus(Map<String, Object> row) {
    var result = new LinkedHashMap<String, Object>();
    for (String key :
        List.of(
            "state",
            "revision",
            "attempts",
            "nextRetryAt",
            "leaseExpiresAt",
            "errorCategory",
            "failureStage")) result.put(key, row.get(key));
    if ("PROCESSING".equals(result.get("state"))
        && result.get("leaseExpiresAt") instanceof Number expiry
        && expiry.longValue() <= System.currentTimeMillis()) {
      boolean exhausted = ((Number) result.get("attempts")).intValue() >= MAX_ATTEMPTS;
      result.put("state", exhausted ? "FAILED" : "PENDING");
      result.put("errorCategory", "LEASE_EXPIRED");
      result.put("failureStage", "ASSESSMENT");
      result.put("leaseExpired", true);
    }
    return result;
  }

  public Map<String, Object> claim(String session, String owner, String generation, long now) {
    var row = locked(session);
    String state = String.valueOf(row.get("state"));
    if ("PROCESSING".equals(state)
        && owner.equals(row.get("lease_owner"))
        && hash(generation).equals(row.get("lease_token_hash"))
        && expiry(row) <= now)
      throw invalid("KNOWLEDGE_JOB_LEASE_CONFLICT", "原领取请求已过期，请使用新的领取请求编号");
    if (state.equals("PROCESSING") && expiry(row) > now) {
      requireLease(row, owner, generation, now);
      return status(session);
    }
    if (!Set.of("PENDING", "PROCESSING").contains(state)
        || ((Number) row.get("next_retry_at")).longValue() > now)
      throw invalid("KNOWLEDGE_JOB_NOT_READY", "评估任务尚不可领取，请回读处理状态");
    if (((Number) row.get("attempts")).intValue() >= MAX_ATTEMPTS)
      throw invalid("KNOWLEDGE_RETRY_EXHAUSTED", "评估重试次数已耗尽，请检查失败原因");
    jdbc.update(
        "UPDATE agent_run_knowledge_job SET"
            + " state='PROCESSING',attempts=attempts+1,revision=revision+1,lease_owner=?,lease_token_hash=?,lease_expires_at=?,update_time=?"
            + " WHERE session_id=?",
        owner,
        hash(generation),
        now + LEASE_MS,
        now,
        session);
    return status(session);
  }

  public Map<String, Object> heartbeat(String session, String owner, String generation, long now) {
    requireLease(locked(session), owner, generation, now);
    jdbc.update(
        "UPDATE agent_run_knowledge_job SET lease_expires_at=?,update_time=? WHERE session_id=?",
        now + LEASE_MS,
        now,
        session);
    return status(session);
  }

  public void requireAssessmentLease(String session, String owner, Object generation, long now) {
    var rows =
        jdbc.queryForList(
            "SELECT * FROM agent_run_knowledge_job WHERE session_id=? FOR UPDATE", session);
    if (rows.isEmpty()) return;
    var row = rows.getFirst();
    if ("PROCESSING".equals(row.get("state"))) requireLease(row, owner, generation, now);
    else if (generation != null) throw invalid("KNOWLEDGE_JOB_LEASE_CONFLICT", "评估租约已结束，请回读当前状态");
  }

  public void complete(String session, String state, String category, String stage, long now) {
    jdbc.update(
        "UPDATE agent_run_knowledge_job SET"
            + " state=?,revision=revision+1,lease_owner=NULL,lease_token_hash=NULL,lease_expires_at=NULL,last_error_category=?,last_failure_stage=?,update_time=?"
            + " WHERE session_id=?",
        state,
        category,
        stage,
        now,
        session);
  }

  public Map<String, Object> retry(String project, String session, long now) {
    enqueueIfRequired(project, session, now);
    var row = locked(session);
    int attempts = ((Number) row.get("attempts")).intValue();
    if (attempts >= MAX_ATTEMPTS) throw invalid("KNOWLEDGE_RETRY_EXHAUSTED", "评估重试次数已耗尽，请检查失败原因");
    boolean expired = "PROCESSING".equals(row.get("state")) && expiry(row) <= now;
    if (!expired && !Set.of("FAILED", "PENDING").contains(String.valueOf(row.get("state"))))
      throw invalid("KNOWLEDGE_JOB_NOT_RETRYABLE", "当前处理状态不允许重试");
    long delay = attempts == 0 ? 0 : Math.min(60000L, 1000L << attempts);
    jdbc.update(
        "UPDATE agent_run_knowledge_job SET"
            + " state='PENDING',revision=revision+1,lease_owner=NULL,lease_expires_at=NULL,lease_token_hash=NULL,next_retry_at=?,update_time=?"
            + " WHERE session_id=?",
        now + delay,
        now,
        session);
    return status(session);
  }

  private Map<String, Object> locked(String id) {
    var rows =
        jdbc.queryForList(
            "SELECT * FROM agent_run_knowledge_job WHERE session_id=? FOR UPDATE", id);
    if (rows.isEmpty()) throw invalid("KNOWLEDGE_JOB_NOT_FOUND", "尚无评估任务，请先结束运行或补建待办");
    return rows.getFirst();
  }

  private long expiry(Map<String, Object> row) {
    return row.get("lease_expires_at") instanceof Number n ? n.longValue() : 0;
  }

  private void requireLease(Map<String, Object> row, String owner, Object generation, long now) {
    if (!"PROCESSING".equals(row.get("state"))
        || !owner.equals(row.get("lease_owner"))
        || !(generation instanceof String s)
        || !hash(s).equals(row.get("lease_token_hash"))
        || expiry(row) <= now)
      throw invalid("KNOWLEDGE_JOB_LEASE_CONFLICT", "评估租约无效或已过期，请重新领取并回读状态");
  }

  private String hash(String value) {
    return org.apache.commons.codec.digest.DigestUtils.sha256Hex(value);
  }

  private BusinessGovernanceException invalid(String code, String message) {
    return new BusinessGovernanceException(code, message);
  }
}
