package io.metersphere.agent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.security.BusinessAssetSafety;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** External run lifecycle. Connection, verdict, archival and knowledge are independent. */
@Service
@Transactional(rollbackFor = Exception.class)
public class AgentRunLifecycleService {
  private final JdbcTemplate jdbc;
  private final ExternalExecutorService external;
  private final AgentRunKnowledgeJobService jobs;

  @org.springframework.beans.factory.annotation.Value(
      "${agent.executor.heartbeat-timeout-ms:90000}")
  private long heartbeatTimeoutMillis = 90000;

  private final ObjectMapper json = new ObjectMapper();
  @jakarta.annotation.Resource private GlobalAssetAccess global;
  @jakarta.annotation.Resource private AgentBusinessAccess access;
  @jakarta.annotation.Resource private BusinessReuseRecordService records;
  @jakarta.annotation.Resource private BusinessKnowledgeService knowledge;
  @org.springframework.beans.factory.annotation.Autowired(required=false)
  private ExecutionPlanService executionFlow;

  public AgentRunLifecycleService(JdbcTemplate jdbc, ExternalExecutorService external) {
    this.jdbc = jdbc;
    this.external = external;
    this.jobs = new AgentRunKnowledgeJobService(jdbc);
  }

  public Map<String, Object> start(String project, String executor, String request, String title) {
    return start(project, executor, request, title, null);
  }

  public Map<String, Object> start(
      String project, String executor, String request, String title, String previousSession) {
    safe(title, 255);
    validateRequest(request);
    if (previousSession != null) {
      safe(previousSession, 64);
      external.requireSessionReference(project, previousSession);
      load(previousSession, false);
    }
    var connection = external.connect(project, executor, request);
    String id = (String) connection.get("sessionId");
    if (id.equals(previousSession)) throw invalid("RUN_SOURCE_CONFLICT", "重新测试不能引用自身，请使用新的任务请求编号");
    owned(project, id, true);
    var rows =
        jdbc.queryForList(
            "SELECT title,previous_session_id FROM agent_run_lifecycle WHERE session_id=? FOR"
                + " UPDATE",
            id);
    if (rows.isEmpty()) {
      jdbc.update(
          "INSERT INTO agent_run_lifecycle(session_id,title,previous_session_id,scope_json)"
              + " VALUES(?,?,?,'[]')",
          id,
          title,
          previousSession);
      external.event(
          project,
          id,
          "lifecycle:start",
          "OBSERVATION",
          "PREPARING",
          "NONE",
          "RUNNING",
          "已接受测试任务，开始准备",
          null);
    } else if (!title.equals(rows.getFirst().get("title"))
        || !Objects.equals(previousSession, rows.getFirst().get("previous_session_id")))
      throw invalid("RUN_REQUEST_CONFLICT", "原任务标题与本次登记不一致");
    return get(project, id);
  }

  public Map<String, Object> update(
      String project, String id, String request, Map<String, Object> data) {
    owned(project, id, true);
    if (replay(id, request, "UPDATE", data)) return get(project, id);
    var run = load(id);
    active(run);
    revision(run, data);
    if (!Set.of(
            "phase",
            "scope",
            "reason",
            "materials",
            "expectedRevision",
            "waitCategory",
            "requiredSupport",
            "recoverySteps")
        .containsAll(data.keySet())) throw invalid("RUN_FIELDS_INVALID", "阶段更新包含未知字段");
    String phase = text(data, "phase", 24);
    if (!phase.equals("WAITING") && run.get("checkpoint_id") != null)
      throw invalid("RUN_RECOVERY_REQUIRED", "该运行已有检查点，请核对未知操作后使用恢复入口");
    if (!Set.of("PREPARING", "EXECUTING", "WAITING").contains(phase))
      throw invalid("RUN_PHASE_INVALID", "执行阶段无效");
    if (phase.equals("PREPARING") && run.get("execution_started_at") != null)
      throw invalid("RUN_PHASE_INVALID", "已进入执行阶段，不能回退为准备中");
    if (phase.equals("WAITING")) text(data, "reason", 2000);
    if (phase.equals("WAITING")) {
      if (data.containsKey("waitCategory")) {
        if (!Set.of(
                "LOGIN_REQUIRED",
                "DEVICE_REQUIRED",
                "TEST_DATA_REQUIRED",
                "EXTERNAL_RECEIPT_PENDING",
                "ENVIRONMENT_UNAVAILABLE",
                "OTHER")
            .contains(text(data, "waitCategory", 64))) throw invalid("RUN_WAIT_INVALID", "等待分类无效");
        text(data, "requiredSupport", 2000);
        text(data, "recoverySteps", 2000);
      }
      jdbc.update(
          "UPDATE agent_run_lifecycle SET wait_json=? WHERE session_id=?", encode(data), id);
    }
    String scope = String.valueOf(run.get("scope_json"));
    if (data.containsKey("scope")) {
      var keys = keys(data.get("scope"));
      if (!read(scope, List.class).isEmpty() && !scope.equals(encode(keys)))
        throw invalid("RUN_SCOPE_FROZEN", "测试范围已固定，不能静默替换");
      scope = encode(keys);
    }
    if (phase.equals("EXECUTING") && read(scope, List.class).isEmpty())
      throw invalid("RUN_SCOPE_REQUIRED", "执行前请固定测试检查点范围");
    if (phase.equals("EXECUTING"))
      jdbc.update(
          "UPDATE agent_run_lifecycle SET execution_started_at=COALESCE(execution_started_at,?)"
              + " WHERE session_id=?",
          System.currentTimeMillis(),
          id);
    jdbc.update(
        "UPDATE agent_run_lifecycle SET phase=?,scope_json=?,revision=revision+1 WHERE"
            + " session_id=?",
        phase,
        scope,
        id);
    if (data.containsKey("materials")) {
      if (!(data.get("materials") instanceof List<?> materials) || materials.size() > 100)
        throw invalid("RUN_MATERIALS_INVALID", "资料引用数量无效");
      for (Object material : materials) {
        if (!(material instanceof Map<?, ?> raw))
          throw invalid("RUN_MATERIALS_INVALID", "每份资料须提供真实标识及版本或哈希");
        Map<String, Object> ref = new LinkedHashMap<>();
        raw.forEach((k, v) -> ref.put(String.valueOf(k), v));
        if (!Set.of("id", "version", "hash", "title").containsAll(ref.keySet()))
          throw invalid("RUN_MATERIALS_INVALID", "资料引用包含未知字段");
        text(ref, "id", 255);
        if (!ref.containsKey("version") && !ref.containsKey("hash"))
          throw invalid("RUN_MATERIALS_INVALID", "资料须提供版本或内容哈希");
        for (String field : List.of("version", "hash", "title"))
          if (ref.containsKey(field)) text(ref, field, 255);
      }
      String payload = encode(materials);
      safe(payload, 30000);
      if (run.get("execution_started_at") != null
          && !payload.equals(Objects.toString(run.get("materials_json"), "[]")))
        throw invalid("RUN_MATERIALS_FROZEN", "执行已开始，资料引用已固定；需要新基准时请另建真实运行");
      jdbc.update(
          "UPDATE agent_run_lifecycle SET materials_json=? WHERE session_id=?", payload, id);
    }
    external.event(
        project,
        id,
        request,
        "OBSERVATION",
        phase,
        "NONE",
        "RUNNING",
        Objects.toString(data.get("reason"), "阶段更新"),
        null);
    receipt(id, request, "UPDATE", data);
    return get(project, id);
  }

  public Map<String, Object> finish(
      String project, String id, String request, Map<String, Object> data) {
    owned(project, id, true);
    if (replay(id, request, "FINISH", data)) return get(project, id);
    var run = load(id);
    active(run);
    revision(run, data);
    String outcome = text(data, "outcome", 24);
    if (executionFlow != null) executionFlow.validateFinish(project, id, data);
    if (!Set.of("SUCCESS", "FAILED", "CANCELED", "BLOCKED").contains(outcome))
      throw invalid("RUN_OUTCOME_INVALID", "测试终态无效");
    text(data, "retention", 2000);
    var scope = read(String.valueOf(run.get("scope_json")), List.class);
    if (scope.isEmpty() && !Set.of("CANCELED", "BLOCKED").contains(outcome))
      throw invalid("RUN_SCOPE_REQUIRED", "结束前请固定测试范围并交代未执行项");
    if (!(data.get("results") instanceof List<?> results) || results.size() > 1000)
      throw invalid("RUN_RESULTS_INVALID", "请提供范围内各项执行结果");
    Set<String> covered = new HashSet<>();
    boolean failed = false, skipped = false;
    for (Object item : results) {
      if (!(item instanceof Map<?, ?> raw)) throw invalid("RUN_RESULTS_INVALID", "检查点结果无效");
      Map<String, Object> row = new LinkedHashMap<>();
      raw.forEach((k, v) -> row.put(String.valueOf(k), v));
      String key = text(row, "key", 128), result = text(row, "result", 24);
      text(row, "actual", 10000);
      if (!covered.add(key) || !Set.of("PASS", "FAIL", "NOT_EXECUTED").contains(result))
        throw invalid("RUN_RESULTS_INVALID", "检查点重复或结果无效");
      failed |= result.equals("FAIL");
      skipped |= result.equals("NOT_EXECUTED");
      if (result.equals("NOT_EXECUTED")) text(row, "reason", 2000);
    }
    if (!covered.equals(new HashSet<>(scope)))
      throw invalid("RUN_SCOPE_INCOMPLETE", "所有检查点均需提供结果或未执行原因");
    if (outcome.equals("SUCCESS") && (failed || skipped))
      throw invalid("RUN_OUTCOME_MISMATCH", "成功结论不能包含失败或未执行项");
    if (outcome.equals("FAILED") && !failed) throw invalid("RUN_OUTCOME_MISMATCH", "失败结论需有失败检查点");
    if (Set.of("BLOCKED", "CANCELED").contains(outcome)) text(data, "reason", 2000);
    if (outcome.equals("BLOCKED")) {
      text(data, "requiredSupport", 2000);
      text(data, "recoverySteps", 2000);
    }
    String payload = encode(data);
    safe(payload, 500000);
    long now = System.currentTimeMillis();
    jdbc.update(
        "UPDATE agent_run_lifecycle SET"
            + " phase='TERMINAL',outcome=?,result_json=?,finished_at=?,revision=revision+1 WHERE"
            + " session_id=?",
        outcome,
        payload,
        now,
        id);
    external.event(
        project,
        id,
        request,
        "COMPLETE",
        "FINISH",
        "NONE",
        outcome.equals("SUCCESS") ? "PASSED" : outcome.equals("FAILED") ? "FAILED" : "BLOCKED",
        "测试结束；事实归档独立处理",
        null);
    receipt(id, request, "FINISH", data);
    if (run.get("knowledge_json") == null) {
      jobs.enqueueIfRequired(project, id, now);
      jdbc.update(
          "UPDATE agent_run_lifecycle SET knowledge_json=? WHERE session_id=?",
          encode(Map.of("state", "PENDING")),
          id);
    }
    return get(project, id);
  }

  public Map<String, Object> get(String project, String id) {
    owned(project, id, false);
    var row = load(id);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("sessionId", id);
    result.put("title", row.get("title"));
    result.put("previousSessionId", row.get("previous_session_id"));
    result.put(
        "submissionIds",
        jdbc.queryForList(
            "SELECT submission_id FROM agent_run_submission WHERE session_id=? ORDER BY"
                + " create_time,submission_id FOR UPDATE",
            String.class,
            id));
    result.put("phase", row.get("phase"));
    result.put("outcome", row.get("outcome"));
    result.put("revision", row.get("revision"));
    result.put("scope", read(String.valueOf(row.get("scope_json")), List.class));
    result.put(
        "materials",
        row.get("materials_json") == null
            ? List.of()
            : read(String.valueOf(row.get("materials_json")), List.class));
    result.put(
        "results",
        row.get("result_json") == null
            ? Map.of()
            : read(String.valueOf(row.get("result_json")), Map.class));
    result.put(
        "knowledge",
        row.get("knowledge_json") == null
            ? Map.of("state", "NOT_ASSESSED")
            : read(String.valueOf(row.get("knowledge_json")), Map.class));
    result.put("finishedAt", row.get("finished_at"));
    result.put(
        "resultSummary",
        AgentRunPresentation.summarize(((Map<?, ?>) result.get("results")).get("results")));
    result.put("closure", AgentRunPresentation.closure(row.get("phase"), result.get("knowledge")));
    result.put("knowledgeJob", jobs.status(id));
    if (Set.of("PENDING", "NOT_ASSESSED")
            .contains(String.valueOf(((Map<?, ?>) result.get("knowledge")).get("state")))
        && !((Map<?, ?>) result.get("knowledgeJob")).isEmpty()) {
      result.put(
          "knowledge", Map.of("state", ((Map<?, ?>) result.get("knowledgeJob")).get("state")));
      result.put(
          "closure", AgentRunPresentation.closure(row.get("phase"), result.get("knowledge")));
    }
    result.put(
        "waiting",
        row.get("wait_json") == null
            ? Map.of()
            : read(String.valueOf(row.get("wait_json")), Map.class));
    result.put("checkpointId", row.get("checkpoint_id"));
    result.put("checkpoint", checkpointDetail(id, row.get("checkpoint_id")));
    result.put(
        "operationHistory",
        BusinessAssetRows.canonical(
            jdbc.queryForList(
                "SELECT request_id AS requestId,action,request_hash AS requestHash,create_time AS"
                    + " createTime FROM agent_run_operation WHERE session_id=? ORDER BY create_time"
                    + " DESC,request_id DESC LIMIT 50 FOR UPDATE",
                id),
            "requestId",
            "action",
            "requestHash",
            "createTime"));
    return result;
  }

  public Map<String, Object> manage(Map<String, Object> args) {
    try {
      return manageAuthorized(args);
    } catch (RuntimeException failure) {
      String session = diagnostic(args.get("sessionId")),
          request = diagnostic(args.get("requestId")),
          action = diagnostic(args.get("action"));
      org.slf4j.LoggerFactory.getLogger(AgentRunLifecycleService.class)
          .warn("AGENT_RUN_CONTEXT sessionId={} requestId={} action={}", session, request, action);
      io.metersphere.agent.security.AgentSafeDiagnostics.failure(
          org.slf4j.LoggerFactory.getLogger(AgentRunLifecycleService.class),
          "AGENT_RUN_FAILED",
          action,
          session.equals("UNAVAILABLE") ? request : session,
          failure instanceof BusinessGovernanceException safe
              ? safe.code()
              : "RUN_OPERATION_FAILED",
          failure);
      throw failure;
    }
  }

  private Map<String, Object> manageAuthorized(Map<String, Object> args) {
    String action = text(args, "action", 24), project = text(args, "projectId", 64);
    if (action.equals("LIST")) return list(project, args);
    if (action.equals("KNOWLEDGE_JOBS")) return knowledgeJobs(project, args);
    if (action.equals("SOURCE"))
      return records.sourceFacts(project, text(args, "sourceType", 32), text(args, "sourceId", 64));
    if (action.equals("START"))
      return start(
          project,
          text(args, "executorId", 64),
          text(args, "requestId", 128),
          text(args, "title", 255),
          args.containsKey("previousSessionId") ? text(args, "previousSessionId", 64) : null);
    String id = text(args, "sessionId", 64);
    if (action.equals("RECEIPT"))
      return operationReceipt(project, id, text(args, "requestId", 128));
    if (action.equals("GET")) return get(project, id);
    Map<String, Object> data =
        args.get("data") instanceof Map<?, ?> m
            ? json.convertValue(m, new TypeReference<>() {})
            : Map.of();
    return switch (action) {
      case "UPDATE" -> update(project, id, text(args, "requestId", 128), data);
      case "FINISH" -> finish(project, id, text(args, "requestId", 128), data);
      case "LINK_SUBMISSION" -> link(project, id, text(args, "requestId", 128), data);
      case "KNOWLEDGE" -> assess(project, id, text(args, "requestId", 128), data);
      case "HEARTBEAT" -> heartbeat(project, id, text(args, "requestId", 128), data);
      case "CHECKPOINT" -> saveCheckpoint(project, id, text(args, "requestId", 128), data);
      case "RECOVER" -> recover(project, id, text(args, "requestId", 128), data);
      case "KNOWLEDGE_CLAIM", "KNOWLEDGE_HEARTBEAT", "KNOWLEDGE_RETRY" ->
          knowledgeJob(project, id, text(args, "requestId", 128), action, data);
      default -> throw invalid("RUN_ACTION_INVALID", "运行操作无效");
    };
  }

  public Map<String, Object> link(
      String project, String id, String request, Map<String, Object> data) {
    owned(project, id, true);
    if (replay(id, request, "LINK", data)) return get(project, id);
    active(load(id));
    String submission = text(data, "submissionId", 64);
    var token = AgentTokenContext.get();
    var accepted =
        jdbc.queryForList(
            "SELECT id FROM agent_case_submission WHERE id=? AND project_id=? AND token_id=?"
                + " AND user_id=? AND gate_status='ACCEPTED' FOR UPDATE",
            String.class,
            submission,
            project,
            token.getId(),
            token.getUserId());
    if (accepted.size() != 1) throw AgentBusinessAccess.denied();
    var existing =
        jdbc.queryForList(
            "SELECT session_id FROM agent_run_submission WHERE submission_id=? FOR UPDATE",
            String.class,
            submission);
    if (!existing.isEmpty() && !existing.getFirst().equals(id))
      throw invalid("RUN_SOURCE_CONFLICT", "该提交已关联另一运行");
    if (existing.isEmpty())
      jdbc.update(
          "INSERT INTO agent_run_submission VALUES(?,?,?)",
          submission,
          id,
          System.currentTimeMillis());
    receipt(id, request, "LINK", data);
    return get(project, id);
  }

  public Map<String, Object> assess(
      String project, String id, String request, Map<String, Object> data) {
    owned(project, id, true);
    if (replay(id, request, "KNOWLEDGE", data)) return get(project, id);
    revision(load(id), data);
    jobs.requireAssessmentLease(
        id, AgentTokenContext.get().getId(), data.get("leaseId"), System.currentTimeMillis());
    var previous = load(id);
    if (previous.get("knowledge_json") != null
        && "PUBLISHED"
            .equals(read(String.valueOf(previous.get("knowledge_json")), Map.class).get("state")))
      throw invalid("RUN_KNOWLEDGE_PUBLISHED", "已发布结论不能覆盖，请创建新一轮评估运行");
    String state = text(data, "state", 24);
    text(data, "reason", 2000);
    if (!Set.of("NO_CHANGE", "CANDIDATE", "PUBLISHED", "FAILED").contains(state))
      throw invalid("RUN_KNOWLEDGE_INVALID", "知识处理状态无效");
    if (data.containsKey("assessmentVersion")) {
      if (!(data.get("assessmentVersion") instanceof Number n)
          || n.intValue() != 2
          || n.doubleValue() != 2) throw invalid("RUN_KNOWLEDGE_INVALID", "评估契约版本无效");
      if (state.equals("NO_CHANGE")) {
        text(data, "basis", 10000);
        keys(data.get("assessedScope"));
      }
    }
    if (state.equals("FAILED")) {
      if (data.containsKey("failureStage")) text(data, "failureStage", 64);
      if (data.containsKey("errorCategory")
          && !diagnostic(data.get("errorCategory")).equals(data.get("errorCategory")))
        throw invalid("RUN_KNOWLEDGE_INVALID", "错误分类无效");
    }
    if (state.equals("PUBLISHED")) {
      String asset = text(data, "assetId", 64), version = text(data, "versionId", 64);
      var published =
          knowledge.requestStatus(project, "PUBLISH", text(data, "publicationRequestId", 128));
      if (!asset.equals(published.get("assetId")) || !version.equals(published.get("versionId")))
        throw invalid("RUN_KNOWLEDGE_INVALID", "发布回执与知识版本不匹配");
      knowledge.knowledge(project, asset, version);
    }
    if (state.equals("CANDIDATE")) {
      text(data, "difference", 10000);
      text(data, "basis", 10000);
      text(data, "environment", 2000);
      if (!(data.get("baseline") instanceof Map<?, ?> raw))
        throw invalid("RUN_KNOWLEDGE_INVALID", "候选须说明原知识版本或首次建立知识");
      Map<String, Object> baseline = new LinkedHashMap<>();
      raw.forEach((k, v) -> baseline.put(String.valueOf(k), v));
      if (Boolean.TRUE.equals(baseline.get("newKnowledge"))) {
        if (!baseline.keySet().equals(Set.of("newKnowledge")))
          throw invalid("RUN_KNOWLEDGE_INVALID", "首次知识声明不能同时包含旧版本");
      } else {
        if (!baseline.keySet().equals(Set.of("assetId", "versionId")))
          throw invalid("RUN_KNOWLEDGE_INVALID", "候选须提供原知识资产与固定版本");
        knowledge.knowledge(
            project, text(baseline, "assetId", 64), text(baseline, "versionId", 64));
      }
    }
    String payload = encode(data);
    safe(payload, 30000);
    jdbc.update(
        "UPDATE agent_run_lifecycle SET knowledge_json=?,revision=revision+1 WHERE session_id=?",
        payload,
        id);
    receipt(id, request, "KNOWLEDGE", data);
    jobs.complete(
        id,
        state,
        String.valueOf(data.getOrDefault("errorCategory", "NONE")),
        String.valueOf(data.getOrDefault("failureStage", "ASSESSMENT")),
        System.currentTimeMillis());
    return get(project, id);
  }

  public Map<String, Object> list(String project, Map<String, Object> args) {
    var auth = global.context(project);
    String actor = auth.actorId();
    int size = 20;
    if (args.containsKey("size")) {
      if (!(args.get("size") instanceof Number n) || n.doubleValue() != n.intValue())
        throw invalid("RUN_PAGE_INVALID", "每页数量须为1至100的整数");
      size = n.intValue();
    }
    if (size < 1 || size > 100) throw invalid("RUN_PAGE_INVALID", "每页数量须在1至100之间");
    List<String> selects = new ArrayList<>();
    List<Object> parameters = new ArrayList<>();
    String requested = args.get("sourceType") instanceof String s ? s : "";
    if (!Set.of("", "TASK", "SUBMISSION", "EXTERNAL_SESSION").contains(requested))
      throw invalid("RUN_SOURCE_INVALID", "运行来源无效");
    if ((requested.isEmpty() || requested.equals("EXTERNAL_SESSION"))
        && access.userHasPermission(actor, project, "AI_EXECUTION:READ")
        && access.userHasPermission(actor, project, "BUSINESS_ASSET:READ")) {
      String owner = "";
      var token = AgentTokenContext.get();
      if (token != null) {
        owner = " AND s.token_id=? AND s.actor_id=?";
      }
      selects.add(
          "SELECT 'EXTERNAL_SESSION' AS source_type,s.id,s.id AS"
              + " root_id,COALESCE(l.title,s.executor_id) AS title,COALESCE(l.phase,'LEGACY') AS"
              + " phase,COALESCE(l.outcome,'UNKNOWN') AS"
              + " outcome,s.status,s.create_time,s.heartbeat_at,l.finished_at,s.executor_id,l.knowledge_json"
              + " FROM external_executor_session s LEFT JOIN agent_run_lifecycle l ON"
              + " l.session_id=s.id WHERE s.project_id=?"
              + owner);
      parameters.add(project);
      if (token != null) {
        parameters.add(token.getId());
        parameters.add(actor);
      }
    }
    if ((requested.isEmpty() || requested.equals("TASK"))
        && access.userHasPermission(actor, project, "AI_EXECUTION:READ")) {
      selects.add(
          "SELECT 'TASK' AS source_type,a.id,t.id AS root_id,t.name AS title,a.status AS"
              + " phase,a.status AS outcome,a.status,a.start_time AS create_time,a.start_time AS"
              + " heartbeat_at,a.finish_time AS finished_at,a.executor_id,NULL AS knowledge_json"
              + " FROM ai_execution_attempt a JOIN ai_execution_task t ON t.id=a.task_id WHERE"
              + " t.project_id=?");
      parameters.add(project);
    }
    if ((requested.isEmpty() || requested.equals("SUBMISSION"))
        && access.userHasPermission(actor, project, "FUNCTIONAL_CASE:READ")) {
      selects.add(
          "SELECT 'SUBMISSION' AS source_type,s.id,s.case_id AS root_id,c.name AS title,'TERMINAL'"
              + " AS phase,s.result AS outcome,s.result AS status,s.create_time,s.create_time AS"
              + " heartbeat_at,s.create_time AS finished_at,s.user_id AS executor_id,NULL AS"
              + " knowledge_json FROM agent_case_submission s JOIN functional_case c ON"
              + " c.id=s.case_id AND c.project_id=s.project_id WHERE s.project_id=? AND c.deleted=0"
              + " AND s.gate_status='ACCEPTED'");
      parameters.add(project);
    }
    if (selects.isEmpty()) throw AgentBusinessAccess.denied();
    String where = " WHERE 1=1";
    if (args.containsKey("sourceId")) {
      if (requested.isEmpty() || !(args.get("sourceId") instanceof String sourceId)
          || !sourceId.matches("[A-Za-z0-9_-]{1,64}"))
        throw invalid("RUN_SOURCE_INVALID", "请指定有效的运行来源和编号");
      where += " AND runs.id=?";
      parameters.add(sourceId);
    }
    if (Boolean.TRUE.equals(args.get("knowledgeJobsOnly")))
      where +=
          " AND source_type='EXTERNAL_SESSION' AND EXISTS(SELECT 1 FROM agent_run_knowledge_job j"
              + " WHERE j.session_id=runs.id AND j.state IN ('PENDING','PROCESSING','FAILED'))";
    if (args.get("keyword") instanceof String keyword && !keyword.isBlank()) {
      safe(keyword, 255);
      where += " AND title LIKE ?";
      parameters.add("%" + keyword + "%");
    }
    if (args.get("status") instanceof String status && !status.isBlank()) {
      safe(status, 24);
      where += " AND (phase=? OR outcome=?)";
      parameters.add(status);
      parameters.add(status);
    }
    for (String field : List.of("createdAfter", "createdBefore"))
      if (args.containsKey(field)) {
        if (!(args.get(field) instanceof Number n)
            || n.longValue() < 0
            || n.doubleValue() != n.longValue()) throw invalid("RUN_PAGE_INVALID", "时间筛选无效");
        where += " AND create_time" + (field.equals("createdAfter") ? ">=" : "<=") + "?";
        parameters.add(n.longValue());
      }
    if (args.get("cursor") instanceof String cursor && !cursor.isBlank()) {
      try {
        if (cursor.length() > 512) throw new IllegalArgumentException();
        var values =
            read(
                new String(
                    Base64.getUrlDecoder().decode(cursor), java.nio.charset.StandardCharsets.UTF_8),
                Map.class);
        long time = ((Number) values.get("time")).longValue();
        String source = (String) values.get("type"), last = (String) values.get("id");
        safe(source, 32);
        safe(last, 64);
        where +=
            " AND (create_time<? OR (create_time=? AND (source_type<? OR (source_type=? AND"
                + " id<?))))";
        parameters.addAll(List.of(time, time, source, source, last));
      } catch (RuntimeException bad) {
        throw invalid("RUN_CURSOR_INVALID", "分页游标无效，请刷新列表");
      }
    }
    parameters.add(size + 1);
    var rows =
        jdbc.queryForList(
            "SELECT * FROM ("
                + String.join(" UNION ALL ", selects)
                + ") runs"
                + where
                + " ORDER BY create_time DESC,source_type DESC,id DESC LIMIT ?",
            parameters.toArray());
    boolean more = rows.size() > size;
    var batch = rows.subList(0, Math.min(size, rows.size()));
    var archives = new HashMap<String, Map<String, Object>>();
    var runDetails = new HashMap<String, Map<String, Object>>();
    var submissionParents = new HashMap<String, Map<String, Object>>();
    var taskCounts = new HashMap<String, List<Map<String, Object>>>();
    var reportedIssues = new HashMap<String, Set<String>>();
    if (!batch.isEmpty()) {
      String marks = String.join(",", Collections.nCopies(batch.size(), "?"));
      Object[] ids = batch.stream().map(row -> row.get("id")).toArray();
      for (var archive :
          jdbc.queryForList(
              "SELECT id,state,source_type,run_id FROM agent_execution_archive WHERE run_id IN ("
                  + marks
                  + ")",
              ids))
        archives.put(
            archive.get("source_type") + ":" + archive.get("run_id"),
            Map.of("id", archive.get("id"), "state", archive.get("state")));
      for (var detail :
          jdbc.queryForList(
              "SELECT session_id,result_json FROM agent_run_lifecycle WHERE session_id IN ("
                  + marks
                  + ")",
              ids)) runDetails.put(String.valueOf(detail.get("session_id")), detail);
      for (var issue :
          jdbc.queryForList(
              "SELECT session_id,error_category FROM external_executor_event WHERE session_id IN ("
                  + marks
                  + ") AND error_category IS NOT NULL AND error_category<>'' AND"
                  + " error_category<>'NONE' AND event_type<>'COMPLETE'",
              ids))
        reportedIssues
            .computeIfAbsent(String.valueOf(issue.get("session_id")), key -> new LinkedHashSet<>())
            .add(diagnostic(issue.get("error_category")));
      var submissions =
          batch.stream()
              .filter(row -> "SUBMISSION".equals(row.get("source_type")))
              .map(row -> row.get("id"))
              .toList();
      if (!submissions.isEmpty()
          && access.userHasPermission(actor, project, "AI_EXECUTION:READ")
          && access.userHasPermission(actor, project, "BUSINESS_ASSET:READ")) {
        var p = new ArrayList<Object>(submissions);
        p.add(project);
        String owner = "";
        var token = AgentTokenContext.get();
        if (token != null) {
          owner = " AND s.token_id=? AND s.actor_id=?";
          p.add(token.getId());
          p.add(actor);
        }
        for (var parent :
            jdbc.queryForList(
                "SELECT r.submission_id,l.session_id,l.knowledge_json FROM agent_run_submission r"
                    + " JOIN agent_run_lifecycle l ON l.session_id=r.session_id JOIN"
                    + " external_executor_session s ON s.id=l.session_id WHERE r.submission_id IN ("
                    + String.join(",", Collections.nCopies(submissions.size(), "?"))
                    + ") AND s.project_id=?"
                    + owner,
                p.toArray()))
          submissionParents.put(String.valueOf(parent.get("submission_id")), parent);
      }
      var tasks =
          batch.stream()
              .filter(row -> "TASK".equals(row.get("source_type")))
              .map(row -> row.get("id"))
              .toList();
      if (!tasks.isEmpty())
        for (var step :
            jdbc.queryForList(
                "SELECT execution_id,step_id,attempt,status FROM ai_execution_step_result WHERE"
                    + " execution_id IN ("
                    + String.join(",", Collections.nCopies(tasks.size(), "?"))
                    + ")",
                tasks.toArray()))
          taskCounts
              .computeIfAbsent(String.valueOf(step.get("execution_id")), k -> new ArrayList<>())
              .add(step);
    }
    List<Map<String, Object>> items = new ArrayList<>();
    var knowledgeIds = new HashSet<String>(runDetails.keySet());
    for (var parent : submissionParents.values())
      knowledgeIds.add(String.valueOf(parent.get("session_id")));
    var jobStates = jobs.statuses(knowledgeIds);
    for (var row : batch) {
      var item = new LinkedHashMap<String, Object>();
      item.put("id", row.get("id"));
      item.put("sourceType", row.get("source_type"));
      item.put("rootId", row.get("root_id"));
      item.put("title", row.get("title"));
      item.put("phase", row.get("phase"));
      item.put("outcome", row.get("outcome"));
      item.put("createdAt", row.get("create_time"));
      item.put("finishedAt", row.get("finished_at"));
      item.put("executorId", row.get("executor_id"));
      String type = String.valueOf(row.get("source_type")), runId = String.valueOf(row.get("id"));
      Object knowledgeState = itemKnowledge(type, row, submissionParents.get(runId));
      if (knowledgeState instanceof Map<?, ?> state
          && state.get("assessmentRunId") instanceof String assessment
          && jobStates.containsKey(assessment)
          && Set.of("PENDING", "NOT_ASSESSED").contains(state.get("state"))) {
        var current = new LinkedHashMap<String, Object>();
        state.forEach((key, value) -> current.put(String.valueOf(key), value));
        current.put("state", jobStates.get(assessment).get("state"));
        knowledgeState = current;
      }
      item.put("knowledge", knowledgeState);
      if (type.equals("SUBMISSION")) {
        item.put("submittedBy", row.get("executor_id"));
        item.put("executorId", null);
      }
      Object checkpointResults = List.of();
      if (type.equals("EXTERNAL_SESSION")
          && runDetails.get(runId) != null
          && runDetails.get(runId).get("result_json") != null)
        checkpointResults =
            read(String.valueOf(runDetails.get(runId).get("result_json")), Map.class)
                .get("results");
      if (type.equals("TASK")) checkpointResults = taskCounts.getOrDefault(runId, List.of());
      if (type.equals("SUBMISSION"))
        checkpointResults = List.of(Map.of("result", row.get("outcome")));
      item.put("resultSummary", AgentRunPresentation.summarize(checkpointResults));
      item.put("summaryUnit", type.equals("SUBMISSION") ? "CASE" : "CHECKPOINT");
      item.put(
          "executionHealth",
          type.equals("EXTERNAL_SESSION") && reportedIssues.containsKey(runId)
              ? Map.of("state", "REPORTED_ISSUE", "categories", reportedIssues.get(runId))
              : Map.of("state", "NO_REPORTED_ERROR"));
      item.put("knowledgeState", ((Map<?, ?>) knowledgeState).get("state"));
      item.put(
          "connection",
          row.get("source_type").equals("EXTERNAL_SESSION")
              ? (!"RUNNING".equals(row.get("status"))
                  ? "CLOSED"
                  : ((Number) row.get("heartbeat_at")).longValue()
                          < System.currentTimeMillis() - heartbeatTimeoutMillis
                      ? "DISCONNECTED"
                      : "ONLINE")
              : "NOT_APPLICABLE");
      item.put(
          "connectionInfo",
          Map.of(
              "state",
              item.get("connection"),
              "lastHeartbeatAt",
              row.get("heartbeat_at") == null ? 0 : row.get("heartbeat_at"),
              "timeoutSeconds",
              heartbeatTimeoutMillis / 1000));
      item.put("archive", archives.getOrDefault(type + ":" + runId, Map.of("state", "NOT_READY")));
      items.add(item);
    }
    String next = "";
    if (more) {
      var last = batch.getLast();
      next =
          Base64.getUrlEncoder()
              .withoutPadding()
              .encodeToString(
                  encode(
                          Map.of(
                              "time",
                              last.get("create_time"),
                              "type",
                              last.get("source_type"),
                              "id",
                              last.get("id")))
                      .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    return Map.of("items", items, "hasMore", more, "nextCursor", next);
  }

  private Map<String, Object> itemKnowledge(
      String type, Map<String, Object> row, Map<String, Object> parent) {
    if (type.equals("TASK")) return Map.of("state", "UNSUPPORTED", "origin", "NONE");
    if (type.equals("SUBMISSION") && parent == null)
      return Map.of("state", "UNLINKED", "origin", "NONE");
    Object raw =
        type.equals("SUBMISSION") ? parent.get("knowledge_json") : row.get("knowledge_json");
    var result =
        new LinkedHashMap<String, Object>(
            raw == null ? Map.of("state", "NOT_ASSESSED") : read(String.valueOf(raw), Map.class));
    // List responses contain summary fields only, not private assessment bodies.
    return Map.of(
        "state",
        result.getOrDefault("state", "NOT_ASSESSED"),
        "origin",
        type.equals("SUBMISSION") ? "PARENT" : "SELF",
        "assessmentRunId",
        type.equals("SUBMISSION") ? parent.get("session_id") : row.get("id"));
  }

  public Map<String, Object> heartbeat(
      String project, String id, String request, Map<String, Object> data) {
    owned(project, id, true);
    validateRequest(request);
    active(load(id));
    long now = System.currentTimeMillis();
    jdbc.update(
        "UPDATE external_executor_session SET heartbeat_at=? WHERE id=? AND status='RUNNING'",
        now,
        id);
    return Map.of(
        "sessionId",
        id,
        "heartbeatAt",
        now,
        "intervalSeconds",
        30,
        "timeoutSeconds",
        heartbeatTimeoutMillis / 1000);
  }

  public Map<String, Object> saveCheckpoint(
      String project, String id, String request, Map<String, Object> data) {
    owned(project, id, true);
    if (replay(id, request, "CHECKPOINT", data)) return get(project, id);
    var run = load(id);
    active(run);
    revision(run, data);
    if (run.get("checkpoint_id") != null)
      throw invalid("RUN_CHECKPOINT_CONFLICT", "当前检查点尚未核对，不能替换；请先恢复或明确结束运行");
    var scope = read(String.valueOf(run.get("scope_json")), List.class);
    if (scope.isEmpty()) throw invalid("RUN_SCOPE_REQUIRED", "请先固定测试范围");
    if (!(data.get("completed") instanceof List<?> completed)
        || !scope.containsAll(completed)
        || new HashSet<>(completed).size() != completed.size())
      throw invalid("RUN_CHECKPOINT_INVALID", "已完成检查点必须属于固定范围且不能重复");
    if (data.containsKey("nextStep")
        && (!scope.contains(text(data, "nextStep", 128))
            || completed.contains(data.get("nextStep"))))
      throw invalid("RUN_CHECKPOINT_INVALID", "下一步必须是尚未完成的固定检查点");
    if (!(data.get("unknownOperations") instanceof List<?> unknown) || unknown.size() > 100)
      throw invalid("RUN_CHECKPOINT_INVALID", "请列出结果未知的操作请求编号，无则为空数组");
    for (Object op : unknown) {
      if (!(op instanceof String s)) throw invalid("RUN_CHECKPOINT_INVALID", "操作编号无效");
      validateRequest(s);
    }
    text(data, "reason", 2000);
    safe(encode(data), 30000);
    jdbc.update(
        "INSERT INTO agent_run_checkpoint VALUES(?,?,?,?,?,?)",
        id,
        request,
        request,
        hash(scope),
        encode(data),
        System.currentTimeMillis());
    jdbc.update(
        "UPDATE agent_run_lifecycle SET"
            + " phase='WAITING',checkpoint_id=?,wait_json=?,revision=revision+1 WHERE session_id=?",
        request,
        encode(
            Map.of(
                "reason",
                data.get("reason"),
                "waitCategory",
                "OTHER",
                "recoverySteps",
                "核对检查点及未知操作后恢复")),
        id);
    receipt(id, request, "CHECKPOINT", data);
    return get(project, id);
  }

  private Map<String, Object> checkpointDetail(String id, Object checkpoint) {
    if (checkpoint == null) return Map.of();
    var rows =
        jdbc.queryForList(
            "SELECT payload_json FROM agent_run_checkpoint WHERE session_id=? AND checkpoint_id=?",
            id,
            checkpoint);
    return rows.isEmpty()
        ? Map.of()
        : read(String.valueOf(rows.getFirst().get("payload_json")), Map.class);
  }

  public Map<String, Object> recover(
      String project, String id, String request, Map<String, Object> data) {
    owned(project, id, true);
    if (replay(id, request, "RECOVER", data)) return get(project, id);
    var run = load(id);
    active(run);
    revision(run, data);
    String checkpoint = text(data, "checkpointId", 128);
    if (!"WAITING".equals(run.get("phase"))
        || !checkpoint.equals(run.get("checkpoint_id"))
        || !Boolean.TRUE.equals(data.get("conditionsVerified")))
      throw invalid("RUN_RECOVERY_REQUIRED", "请核对当前检查点和恢复条件");
    var rows =
        jdbc.queryForList(
            "SELECT scope_hash,payload_json FROM agent_run_checkpoint WHERE session_id=? AND"
                + " checkpoint_id=?",
            id,
            checkpoint);
    if (rows.size() != 1
        || !hash(read(String.valueOf(run.get("scope_json")), List.class))
            .equals(rows.getFirst().get("scope_hash")))
      throw invalid("RUN_SCOPE_CONFLICT", "检查点范围与当前运行不一致");
    var cp = read(String.valueOf(rows.getFirst().get("payload_json")), Map.class);
    var required = new HashSet<>((List<?>) cp.get("unknownOperations"));
    var resolved = new HashSet<String>();
    if (data.get("resolvedOperations") instanceof List<?> operations)
      for (Object op : operations) {
        if (!(op instanceof Map<?, ?> raw)) throw invalid("RUN_RECOVERY_REQUIRED", "操作核对结果无效");
        Map<String, Object> value = json.convertValue(raw, new TypeReference<>() {});
        String key = text(value, "requestId", 128);
        text(value, "resolution", 2000);
        if (!resolved.add(key)) throw invalid("RUN_RECOVERY_REQUIRED", "操作核对编号重复");
      }
    if (!required.equals(resolved))
      throw invalid("RUN_RECOVERY_REQUIRED", "仍有结果未知的操作，请先查询原请求，禁止自动重放");
    safe(encode(data), 30000);
    jdbc.update(
        "UPDATE agent_run_lifecycle SET"
            + " phase='EXECUTING',wait_json=NULL,checkpoint_id=NULL,execution_started_at=COALESCE(execution_started_at,?),revision=revision+1"
            + " WHERE session_id=?",
        System.currentTimeMillis(),
        id);
    jdbc.update(
        "UPDATE external_executor_session SET heartbeat_at=? WHERE id=?",
        System.currentTimeMillis(),
        id);
    receipt(id, request, "RECOVER", data);
    return get(project, id);
  }

  public Map<String, Object> knowledgeJob(
      String project, String id, String request, String action, Map<String, Object> data) {
    var token = AgentTokenContext.get();
    if (token == null && action.equals("KNOWLEDGE_RETRY")) {
      owned(project, id, false);
      var auth = global.authorize(project, "BUSINESS_ASSET:WRITE");
      if (!access.userHasPermission(auth.actorId(), project, "AI_EXECUTION:RUN"))
        throw AgentBusinessAccess.denied();
      var owners =
          jdbc.queryForList(
              "SELECT actor_id FROM external_executor_session WHERE id=? AND project_id=? FOR"
                  + " UPDATE",
              id,
              project);
      if (owners.size() != 1 || !auth.actorId().equals(owners.getFirst().get("actor_id")))
        throw AgentBusinessAccess.denied();
    } else owned(project, id, true);
    validateRequest(request);
    var run = load(id);
    long now = System.currentTimeMillis();
    String owner = token == null ? "" : token.getId();
    if (action.equals("KNOWLEDGE_CLAIM")) {
      if (replay(id, request, "KNOWLEDGE_CLAIM", data)) {
        jobs.requireAssessmentLease(id, owner, request, now);
        return jobs.status(id);
      }
      var claimed = jobs.claim(id, owner, request, now);
      receipt(id, request, "KNOWLEDGE_CLAIM", data);
      return claimed;
    }
    if (action.equals("KNOWLEDGE_HEARTBEAT"))
      return jobs.heartbeat(id, owner, text(data, "leaseId", 128), now);
    if (!"TERMINAL".equals(run.get("phase"))) throw invalid("RUN_NOT_FINISHED", "请先保存测试终态，再补评估待办");
    if (replay(id, request, "KNOWLEDGE_RETRY", data)) return jobs.status(id);
    revision(run, data);
    if (run.get("knowledge_json") != null
        && !Set.of("NOT_ASSESSED", "FAILED", "PENDING")
            .contains(
                String.valueOf(
                    read(String.valueOf(run.get("knowledge_json")), Map.class).get("state"))))
      throw invalid("KNOWLEDGE_JOB_NOT_RETRYABLE", "当前知识结论无需重试");
    var result = jobs.retry(project, id, now);
    jdbc.update(
        "UPDATE agent_run_lifecycle SET knowledge_json=?,revision=revision+1 WHERE session_id=?",
        encode(Map.of("state", "PENDING")),
        id);
    receipt(id, request, "KNOWLEDGE_RETRY", data);
    return result;
  }

  public Map<String, Object> knowledgeJobs(String project, Map<String, Object> args) {
    var filter = new LinkedHashMap<String, Object>();
    filter.put("sourceType", "EXTERNAL_SESSION");
    filter.put("size", args.getOrDefault("size", 20));
    if (args.get("cursor") != null) filter.put("cursor", args.get("cursor"));
    filter.put("knowledgeJobsOnly", true);
    var page = list(project, filter);
    List<Map<String, Object>> pending = new ArrayList<>();
    var ids =
        ((List<?>) page.get("items"))
            .stream().map(value -> String.valueOf(((Map<?, ?>) value).get("id"))).toList();
    var states = jobs.statuses(ids);
    for (Object value : (List<?>) page.get("items")) {
      Map<String, Object> row = json.convertValue(value, new TypeReference<>() {});
      var job = states.getOrDefault(String.valueOf(row.get("id")), Map.of());
      if (Set.of("PENDING", "PROCESSING", "FAILED").contains(String.valueOf(job.get("state"))))
        pending.add(Map.of("sessionId", row.get("id"), "title", row.get("title"), "job", job));
    }
    return Map.of(
        "items", pending, "hasMore", page.get("hasMore"), "nextCursor", page.get("nextCursor"));
  }

  private void owned(String project, String id, boolean write) {
    external.requireSession(project, id, write);
    if (write) {
      var token = AgentTokenContext.get();
      if (token == null) throw AgentBusinessAccess.denied();
      var rows =
          jdbc.queryForList(
              "SELECT id FROM external_executor_session WHERE id=? AND project_id=? AND actor_id=?"
                  + " AND token_id=? FOR UPDATE",
              id,
              project,
              token.getUserId(),
              token.getId());
      if (rows.size() != 1) throw AgentBusinessAccess.denied();
    }
  }

  private Map<String, Object> load(String id) {
    return load(id, true);
  }

  private Map<String, Object> load(String id, boolean current) {
    // Session ownership is locked before mutations; use current reads after any earlier IAM
    // snapshot.
    var rows =
        jdbc.queryForList(
            "SELECT * FROM agent_run_lifecycle WHERE session_id=?" + (current ? " FOR UPDATE" : ""),
            id);
    if (rows.size() != 1) throw invalid("RUN_NOT_REGISTERED", "该历史会话未登记任务范围，不能推断运行事实");
    return rows.getFirst();
  }

  private void active(Map<String, Object> row) {
    if ("TERMINAL".equals(row.get("phase"))) throw invalid("RUN_FINISHED", "运行已结束，不能追加执行操作");
  }

  private boolean replay(String id, String request, String action, Map<String, Object> data) {
    validateRequest(request);
    var rows =
        jdbc.queryForList(
            "SELECT action,request_hash FROM agent_run_operation WHERE session_id=? AND"
                + " request_id=? FOR UPDATE",
            id,
            request);
    if (rows.isEmpty()) return false;
    if (!action.equals(rows.getFirst().get("action"))
        || !hash(data).equals(rows.getFirst().get("request_hash")))
      throw invalid("RUN_REQUEST_CONFLICT", "同一请求编号内容不同");
    return true;
  }

  private void receipt(String id, String request, String action, Map<String, Object> data) {
    String payload = encode(data);
    safe(payload, 500000);
    jdbc.update(
        "INSERT INTO agent_run_operation VALUES(?,?,?,?,?,?)",
        id,
        request,
        action,
        hash(data),
        payload,
        System.currentTimeMillis());
  }

  public Map<String, Object> operationReceipt(String project, String id, String request) {
    owned(project, id, false);
    validateRequest(request);
    var rows =
        jdbc.queryForList(
            "SELECT action,payload_json,create_time FROM agent_run_operation WHERE session_id=? AND"
                + " request_id=? FOR UPDATE",
            id,
            request);
    if (rows.isEmpty()) return Map.of("status", "UNKNOWN");
    var row = rows.getFirst();
    return Map.of(
        "status",
        "RECORDED",
        "requestId",
        request,
        "action",
        row.get("action"),
        "data",
        read(String.valueOf(row.get("payload_json")), Map.class),
        "createdAt",
        row.get("create_time"));
  }

  private void revision(Map<String, Object> run, Map<String, Object> data) {
    if (!(data.get("expectedRevision") instanceof Number n)
        || n.longValue() < 1
        || n.doubleValue() != n.longValue()
        || n.longValue() != ((Number) run.get("revision")).longValue())
      throw invalid("RUN_VERSION_CONFLICT", "运行版本已变化或未提供期望版本，请回读后保留原输入重试");
  }

  private String diagnostic(Object value) {
    if (!(value instanceof String s)
        || !s.matches("[A-Za-z0-9_.:-]{1,128}")
        || s.matches("(?i).*(msat_|msrt_|hfx_|bearer).*+")
        || BusinessAssetSafety.containsSecret(s)) return "UNAVAILABLE";
    return s;
  }

  private String hash(Object data) {
    return org.apache.commons.codec.digest.DigestUtils.sha256Hex(canonical(data));
  }

  private String canonical(Object data) {
    if (data instanceof Map<?, ?> m) {
      var sorted = new TreeMap<String, Object>();
      m.forEach((k, v) -> sorted.put(String.valueOf(k), v));
      return "{"
          + String.join(
              ",",
              sorted.entrySet().stream()
                  .map(e -> encode(e.getKey()) + ":" + canonical(e.getValue()))
                  .toList())
          + "}";
    }
    if (data instanceof List<?> l)
      return "[" + String.join(",", l.stream().map(this::canonical).toList()) + "]";
    return encode(data);
  }

  private List<String> keys(Object data) {
    if (!(data instanceof List<?> list) || list.isEmpty() || list.size() > 1000)
      throw invalid("RUN_SCOPE_INVALID", "测试范围必须包含1至1000个检查点");
    var out = new ArrayList<String>();
    for (Object key : list) {
      if (!(key instanceof String s)) throw invalid("RUN_SCOPE_INVALID", "检查点标识无效");
      safe(s, 128);
      if (out.contains(s)) throw invalid("RUN_SCOPE_INVALID", "检查点不能重复");
      out.add(s);
    }
    return out;
  }

  private String text(Map<String, Object> data, String key, int max) {
    if (!(data.get(key) instanceof String s)) throw invalid("RUN_FIELDS_INVALID", "请提供必要字段：" + key);
    safe(s, max);
    return s;
  }

  private void validateRequest(String request) {
    safe(request, 128);
    if (!request.matches("[A-Za-z0-9_.:-]{1,128}"))
      throw invalid("RUN_REQUEST_INVALID", "请求编号格式无效");
  }

  private void safe(String value, int max) {
    if (value == null
        || value.isBlank()
        || value.length() > max
        || BusinessAssetSafety.containsSecret(value))
      throw invalid("RUN_FIELDS_INVALID", "运行字段为空、过长或包含敏感值");
  }

  private String encode(Object data) {
    try {
      return json.writeValueAsString(data);
    } catch (Exception e) {
      throw invalid("RUN_FIELDS_INVALID", "运行数据格式无效");
    }
  }

  private <T> T read(String value, Class<T> type) {
    try {
      return json.readValue(value, type);
    } catch (Exception e) {
      throw invalid("RUN_FIELDS_INVALID", "运行数据格式无效");
    }
  }

  private BusinessGovernanceException invalid(String code, String message) {
    return new BusinessGovernanceException(code, message);
  }
}
