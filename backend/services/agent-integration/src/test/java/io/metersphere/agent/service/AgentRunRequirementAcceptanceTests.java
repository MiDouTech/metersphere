package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.controller.AgentRunLifecycleController;
import io.metersphere.agent.controller.BusinessGovernanceExceptionHandler;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.tool.AgentRunLifecycleTools;
import io.metersphere.system.domain.AgentToken;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Business scenarios from the approved v1.0, independent of the lifecycle implementation branches.
 * Real external service, lifecycle, HTTP controller and transactional database; IAM is a fixture.
 */
class AgentRunRequirementAcceptanceTests {
  ExternalExecutorServiceTests fixture;
  AgentRunLifecycleService runs;
  MockMvc http;
  String id;
  String scenario;
  final ObjectMapper json = new ObjectMapper();

  ExternalExecutorServiceTests newFixture() {
    return new ExternalExecutorServiceTests();
  }

  @BeforeEach
  void prepare() throws Exception {
    fixture = newFixture();
    fixture.setup();
    runs =
        BusinessAssetTransactionProxy.wrap(
            new AgentRunLifecycleService(fixture.jdbc, fixture.service), fixture.jdbc);
    fixture.jdbc.execute(
        "CREATE TABLE agent_execution_archive(id varchar(64),source_type varchar(32),run_id"
            + " varchar(64),state varchar(32))");
    var global = mock(GlobalAssetAccess.class);
    when(global.context("p")).thenReturn(new GlobalAssetAccess.Scope("org", "actor"));
    var access = mock(AgentBusinessAccess.class);
    when(access.userHasPermission("actor", "p", "AI_EXECUTION:READ")).thenReturn(true);
    when(access.userHasPermission("actor", "p", "BUSINESS_ASSET:READ")).thenReturn(true);
    org.springframework.test.util.ReflectionTestUtils.setField(runs, "global", global);
    org.springframework.test.util.ReflectionTestUtils.setField(runs, "access", access);
    http =
        MockMvcBuilders.standaloneSetup(new AgentRunLifecycleController(runs))
            .defaultRequest(get("/").accept(MediaType.APPLICATION_JSON))
            .setControllerAdvice(
                new BusinessGovernanceExceptionHandler(),
                new io.metersphere.system.controller.handler.ResultResponseBodyAdvice())
            .build();
    id = (String) runs.start("p", "executor", "assignment-one", "无业务知识的云店测试").get("sessionId");
  }

  @BeforeEach
  void scenario(org.junit.jupiter.api.TestInfo info) {
    scenario = info.getTestClass().orElseThrow().getSimpleName() + ":" + info.getDisplayName();
  }

  @AfterEach
  void cleanup() {
    try {
      if (scenario != null && fixture != null && fixture.jdbc != null) {
        var observations =
            BusinessAssetRows.canonical(
                fixture.jdbc.queryForList(
                    "SELECT s.id AS sessionId,s.executor_id AS"
                        + " executorId,l.phase,l.outcome,l.revision FROM external_executor_session"
                        + " s LEFT JOIN agent_run_lifecycle l ON l.session_id=s.id ORDER BY s.id"),
                "sessionId",
                "executorId",
                "phase",
                "outcome",
                "revision");
        java.nio.file.Files.writeString(
            java.nio.file.Path.of("target", "requirements-run-evidence.jsonl"),
            json.writeValueAsString(Map.of("scenario", scenario, "observations", observations))
                + "\n",
            java.nio.file.StandardOpenOption.CREATE,
            java.nio.file.StandardOpenOption.APPEND);
      }
    } catch (Exception evidenceFailure) {
      throw new AssertionError("自测运行证据保存失败", evidenceFailure);
    } finally {
      if (fixture != null) fixture.cleanup();
    }
  }

  Map<String, Object> getRun() {
    return runs.get("p", id);
  }

  int events() {
    return fixture.jdbc.queryForObject(
        "SELECT COUNT(*) FROM external_executor_event WHERE session_id=?", Integer.class, id);
  }

  Map<String, Object> change(String action, String key, Map<String, Object> data) {
    var body = new LinkedHashMap<>(data);
    body.put("expectedRevision", getRun().get("revision"));
    return runs.manage(
        Map.of(
            "action", action, "projectId", "p", "sessionId", id, "requestId", key, "data", body));
  }

  Map<String, Object> result(String key, String outcome) {
    return Map.of("key", key, "result", outcome, "actual", "实际检查结果");
  }

  void execute(List<String> scope) {
    change("UPDATE", "execution", Map.of("phase", "EXECUTING", "scope", scope));
  }

  @Test
  void r03LostStartResponseKeepsOneIdentityAndOnePreparationEvent() {
    int before = events();
    var again = runs.start("p", "executor", "assignment-one", "无业务知识的云店测试");
    assertEquals(id, again.get("sessionId"));
    assertEquals("PREPARING", again.get("phase"));
    assertEquals(before, events());
    assertEquals(
        1,
        fixture.jdbc.queryForObject(
            "SELECT COUNT(*) FROM external_executor_session", Integer.class));
    assertThrows(
        RuntimeException.class, () -> runs.start("p", "executor", "assignment-one", "另一任务"));
    assertEquals(
        1, fixture.jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_lifecycle", Integer.class));
  }

  @Test
  void r05R06DisconnectAndCheckpointRecoveryPreserveIdentityAndUnknownOutcome() {
    change(
        "UPDATE",
        "read",
        Map.of(
            "phase",
            "PREPARING",
            "materials",
            List.of(Map.of("id", "requirement", "version", "1.0"))));
    execute(List.of("login", "query"));
    fixture.jdbc.update("UPDATE external_executor_session SET heartbeat_at=0 WHERE id=?", id);
    var listed =
        (List<Map<String, Object>>)
            runs.list("p", Map.of("sourceType", "EXTERNAL_SESSION")).get("items");
    assertEquals("DISCONNECTED", listed.getFirst().get("connection"));
    assertEquals("UNKNOWN", getRun().get("outcome"));
    fixture.service.event("p", id, "resume", "HEARTBEAT", "CHECK", "NONE", "RUNNING");
    assertEquals(id, getRun().get("sessionId"));
    assertEquals(List.of("login", "query"), getRun().get("scope"));
    assertEquals("EXECUTING", getRun().get("phase"));
    assertNull(getRun().get("finishedAt"));
  }

  @Test
  void r07EventRetryIsExactlyOnceAndConflictingPayloadIsRejected() {
    fixture.service.event(
        "p", id, "observed", "OBSERVATION", "CHECK", "NONE", "RUNNING", "读到真实结果", null);
    int count = events();
    fixture.service.event(
        "p", id, "observed", "OBSERVATION", "CHECK", "NONE", "RUNNING", "读到真实结果", null);
    assertEquals(count, events());
    assertThrows(
        RuntimeException.class,
        () ->
            fixture.service.event(
                "p", id, "observed", "OBSERVATION", "CHECK", "NONE", "RUNNING", "不同结果", null));
    assertEquals(count, events());
    assertEquals("UNKNOWN", getRun().get("outcome"));
    var history =
        (List<Map<String, Object>>) fixture.service.eventHistory("p", id, 1, 100).get("records");
    assertTrue(
        history.stream().allMatch(event -> event.get("eventSequence") instanceof Number),
        "新事件必须有可追溯的服务端序号");
    long latest = ((Number) history.getFirst().get("eventSequence")).longValue();
    fixture.service.event(
        "p", id, "next-observation", "OBSERVATION", "CHECK", "NONE", "RUNNING", "下一检查点", null);
    fixture.jdbc.update(
        "UPDATE external_executor_event SET create_time=1 WHERE session_id=? AND"
            + " request_key='next-observation'",
        id);
    var after =
        (List<Map<String, Object>>) fixture.service.eventHistory("p", id, 1, 100).get("records");
    assertEquals(latest + 1, ((Number) after.getFirst().get("eventSequence")).longValue());
  }

  @Test
  void r08MixedTwentyChecksCannotBeDeclaredSuccessAndFailureKeepsEveryResult() {
    var scope = java.util.stream.IntStream.range(0, 20).mapToObj(i -> "check-" + i).toList();
    execute(scope);
    var results =
        java.util.stream.IntStream.range(0, 20)
            .mapToObj(i -> result(scope.get(i), i < 18 ? "PASS" : "FAIL"))
            .toList();
    assertThrows(
        RuntimeException.class,
        () ->
            change(
                "FINISH",
                "bad-success",
                Map.of("outcome", "SUCCESS", "results", results, "retention", "保留隔离数据")));
    assertEquals("UNKNOWN", getRun().get("outcome"));
    var finished =
        change(
            "FINISH",
            "actual-failure",
            Map.of("outcome", "FAILED", "results", results, "retention", "保留隔离数据"));
    assertEquals("FAILED", finished.get("outcome"));
    assertEquals(20, ((List<?>) ((Map<?, ?>) finished.get("results")).get("results")).size());
    assertEquals(
        "FAILED",
        fixture.jdbc.queryForObject(
            "SELECT status FROM external_executor_session WHERE id=?", String.class, id));
  }

  static List<List<Map<String, Object>>> incompleteResults() {
    return List.of(
        List.of(resultStatic("one", "PASS")),
        List.of(resultStatic("one", "PASS"), resultStatic("one", "PASS")),
        List.of(resultStatic("one", "PASS"), resultStatic("unknown", "FAIL")),
        List.of(resultStatic("one", "PASS"), resultStatic("two", "NOT_EXECUTED")));
  }

  static Map<String, Object> resultStatic(String key, String value) {
    return Map.of("key", key, "result", value, "actual", "真实结果");
  }

  @ParameterizedTest
  @MethodSource("incompleteResults")
  void r09IncompleteDuplicateUnknownOrUnexplainedScopeCannotFinish(
      List<Map<String, Object>> results) {
    execute(List.of("one", "two"));
    int before = events();
    Object revision = getRun().get("revision");
    assertThrows(
        RuntimeException.class,
        () ->
            change(
                "FINISH",
                "invalid",
                Map.of(
                    "outcome", "CANCELED", "results", results, "retention", "保留", "reason", "取消")));
    assertEquals("EXECUTING", getRun().get("phase"));
    assertEquals(revision, getRun().get("revision"));
    assertEquals(before, events());
  }

  @Test
  void r09r10BlockedPreservesUnexecutedReasonAndSupportWithoutInventingSuccess() {
    execute(List.of("one", "two"));
    var results =
        List.of(
            result("one", "PASS"),
            Map.of("key", "two", "result", "NOT_EXECUTED", "actual", "未操作", "reason", "短信网关不可用"));
    var end =
        change(
            "FINISH",
            "blocked",
            Map.of(
                "outcome",
                "BLOCKED",
                "results",
                results,
                "reason",
                "外部网关不可用",
                "requiredSupport",
                "恢复测试网关",
                "recoverySteps",
                "恢复后重测未执行项",
                "retention",
                "保留第一项证据"));
    assertEquals("BLOCKED", end.get("outcome"));
    assertNotNull(end.get("finishedAt"));
    assertEquals(results, ((Map<?, ?>) end.get("results")).get("results"));
  }

  @Test
  void r10CancelDuringPreparationDoesNotInventCheckpoints() {
    var end =
        change(
            "FINISH",
            "cancel",
            Map.of(
                "outcome",
                "CANCELED",
                "results",
                List.of(),
                "reason",
                "用户取消",
                "retention",
                "未产生业务数据"));
    assertEquals(List.of(), end.get("scope"));
    assertEquals("CANCELED", end.get("outcome"));
  }

  @Test
  void r11ConcurrentFinishHasExactlyOneTerminalEventAndOneWinner() throws Exception {
    execute(List.of("one"));
    Object revision = getRun().get("revision");
    var ready = new CountDownLatch(2);
    var go = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(2);
    try {
      var jobs = new ArrayList<Future<Boolean>>();
      for (int i = 0; i < 2; i++) {
        final int n = i;
        jobs.add(
            pool.submit(
                () -> {
                  var token = new AgentToken();
                  token.setId("token");
                  token.setUserId("actor");
                  AgentTokenContext.set(token);
                  ready.countDown();
                  assertTrue(go.await(10, TimeUnit.SECONDS));
                  try {
                    runs.finish(
                        "p",
                        id,
                        "finish-" + n,
                        Map.of(
                            "expectedRevision",
                            revision,
                            "outcome",
                            "SUCCESS",
                            "results",
                            List.of(result("one", "PASS")),
                            "retention",
                            "保留"));
                    return true;
                  } catch (BusinessGovernanceException conflict) {
                    return false;
                  } finally {
                    AgentTokenContext.clear();
                  }
                }));
      }
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      go.countDown();
      int winners = 0;
      for (var job : jobs) if (job.get(20, TimeUnit.SECONDS)) winners++;
      assertEquals(1, winners);
      assertEquals("SUCCESS", getRun().get("outcome"));
      assertEquals(
          1,
          fixture.jdbc.queryForObject(
              "SELECT COUNT(*) FROM external_executor_event WHERE session_id=? AND"
                  + " event_type='COMPLETE'",
              Integer.class,
              id));
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void r12LostFinishResponseHasStableReceiptAndEndTimeAcrossHttpAndNative() throws Exception {
    execute(List.of("one"));
    var data =
        Map.<String, Object>of(
            "expectedRevision",
            getRun().get("revision"),
            "outcome",
            "SUCCESS",
            "results",
            List.of(result("one", "PASS")),
            "retention",
            "保留");
    var input =
        Map.<String, Object>of(
            "action",
            "FINISH",
            "projectId",
            "p",
            "sessionId",
            id,
            "requestId",
            "finish",
            "data",
            data);
    new AgentRunLifecycleTools().executorRunManage(runs).execute(input);
    Object time = getRun().get("finishedAt");
    int before = events();
    var history = (List<Map<String, Object>>) getRun().get("operationHistory");
    assertTrue(
        history.stream()
            .anyMatch(
                operation ->
                    "finish".equals(operation.get("requestId"))
                        && operation.get("createTime") instanceof Number));
    http.perform(get("/execution-runs/" + id).param("projectId", "p"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.operationHistory[0].requestId").isNotEmpty())
        .andExpect(jsonPath("$.data.operationHistory[0].createTime").isNumber());
    http.perform(
            post("/api/execution-runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(input)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.outcome").value("SUCCESS"));
    http.perform(get("/execution-runs/" + id + "/operations/finish").param("projectId", "p"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.status").value("RECORDED"))
        .andExpect(jsonPath("$.data.data.results[0].key").value("one"));
    assertEquals(time, getRun().get("finishedAt"));
    assertEquals(before, events());
    var changed = new LinkedHashMap<>(data);
    changed.put("retention", "不同说明");
    assertThrows(RuntimeException.class, () -> runs.finish("p", id, "finish", changed));
  }

  @Test
  void r13TerminalCannotBeReopenedByStageOrRawEvent() {
    execute(List.of("one"));
    change(
        "FINISH",
        "finish",
        Map.of("outcome", "SUCCESS", "results", List.of(result("one", "PASS")), "retention", "保留"));
    int before = events();
    assertThrows(
        RuntimeException.class, () -> change("UPDATE", "late", Map.of("phase", "EXECUTING")));
    assertThrows(
        RuntimeException.class,
        () ->
            fixture.service.event("p", id, "late-event", "HEARTBEAT", "CHECK", "NONE", "RUNNING"));
    assertEquals(before, events());
    assertEquals("SUCCESS", getRun().get("outcome"));
  }

  @Test
  void r15OtherTokenAndCrossProjectCannotReadOrAlterRunOrReceipt() {
    var token = new AgentToken();
    token.setId("different");
    token.setUserId("actor");
    AgentTokenContext.set(token);
    assertThrows(RuntimeException.class, () -> runs.get("p", id));
    assertThrows(RuntimeException.class, () -> runs.operationReceipt("p", id, "finish"));
    token.setId("token");
    assertThrows(RuntimeException.class, () -> runs.get("other-project", id));
    assertEquals("UNKNOWN", getRun().get("outcome"));
  }

  @Test
  void r19r20KnowledgeFailureAndNoChangeNeverModifyExecutionOrCreateAsset() {
    execute(List.of("one"));
    change(
        "FINISH",
        "finish",
        Map.of("outcome", "SUCCESS", "results", List.of(result("one", "PASS")), "retention", "保留"));
    Object end = getRun().get("finishedAt");
    change("KNOWLEDGE", "unchanged", Map.of("state", "NO_CHANGE", "reason", "只有实例参数改变"));
    change("KNOWLEDGE", "failed", Map.of("state", "FAILED", "reason", "知识发布服务不可用"));
    assertEquals("SUCCESS", getRun().get("outcome"));
    assertEquals(end, getRun().get("finishedAt"));
    assertEquals(
        0, fixture.jdbc.queryForObject("SELECT COUNT(*) FROM business_asset", Integer.class));
    assertEquals(
        "NO_CHANGE",
        ((Map<?, ?>) runs.operationReceipt("p", id, "unchanged").get("data")).get("state"));
  }

  static List<Object> invalidMaterials() {
    return Arrays.asList(
        List.of("资料名称"),
        Collections.singletonList(null),
        List.of(Map.of()),
        List.of(Map.of("id", "requirement")));
  }

  @ParameterizedTest
  @MethodSource("invalidMaterials")
  void r05MaterialSnapshotMustHaveRealReferenceAndVersion(Object materials) {
    int before = events();
    Object revision = getRun().get("revision");
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            change(
                "UPDATE", "bad-materials", Map.of("phase", "PREPARING", "materials", materials)));
    assertEquals(revision, getRun().get("revision"));
    assertEquals(List.of(), getRun().get("materials"));
    assertEquals(before, events());
  }

  @Test
  void r26StorageFailureRollsBackPhaseAndRealExternalEvent() {
    fixture.jdbc.execute("DROP TABLE agent_run_operation");
    int before = events();
    assertThrows(
        RuntimeException.class,
        () ->
            change(
                "UPDATE", "database-fault", Map.of("phase", "EXECUTING", "scope", List.of("one"))));
    assertEquals(before, events());
    assertEquals(
        "PREPARING",
        fixture.jdbc.queryForObject(
            "SELECT phase FROM agent_run_lifecycle WHERE session_id=?", String.class, id));
  }

  @Test
  void r27NewRetestKeepsAnExplicitPreviousRunReference() {
    change(
        "FINISH",
        "cancel",
        Map.of(
            "outcome", "CANCELED", "results", List.of(), "reason", "改为新一轮测试", "retention", "无数据"));
    var next =
        runs.manage(
            Map.of(
                "action",
                "START",
                "projectId",
                "p",
                "executorId",
                "executor",
                "requestId",
                "retest",
                "title",
                "重新测试",
                "previousSessionId",
                id));
    assertNotEquals(id, next.get("sessionId"));
    assertEquals(id, next.get("previousSessionId"));
  }

  @Test
  void r14MultipleSubmissionsAssociateExplicitlyAndForeignOrUnacceptedOnesAreRejected() {
    fixture.jdbc.execute(
        "CREATE TABLE agent_case_submission(id varchar(64),project_id varchar(64),token_id"
            + " varchar(64),user_id varchar(64),gate_status varchar(24))");
    fixture.jdbc.update(
        "INSERT INTO agent_case_submission"
            + " VALUES('one','p','token','actor','ACCEPTED'),('two','p','token','actor','ACCEPTED'),('foreign','other','token','actor','ACCEPTED'),('token-b','p','other','actor','ACCEPTED'),('draft','p','token','actor','DRAFT')");
    for (String submission : List.of("one", "two")) {
      runs.link("p", id, "link-" + submission, Map.of("submissionId", submission));
      runs.link("p", id, "link-" + submission, Map.of("submissionId", submission));
    }
    for (String submission : List.of("foreign", "token-b", "draft", "fabricated"))
      assertThrows(
          RuntimeException.class,
          () -> runs.link("p", id, "link-" + submission, Map.of("submissionId", submission)));
    assertEquals(
        2,
        fixture.jdbc.queryForObject(
            "SELECT COUNT(*) FROM agent_run_submission WHERE session_id=?", Integer.class, id));
    assertInstanceOf(List.class, getRun().get("submissionIds"));
    assertEquals(Set.of("one", "two"), new HashSet<>((List<String>) getRun().get("submissionIds")));
    String another = (String) runs.start("p", "executor", "another", "另一真实任务").get("sessionId");
    assertThrows(
        RuntimeException.class,
        () -> runs.link("p", another, "reuse-one", Map.of("submissionId", "one")));
  }

  @Test
  void r22MixedSourcesWithEqualTimesPageWithoutDuplicatesAndApplyTimeAndStatusFilters() {
    fixture.jdbc.execute("CREATE TABLE ai_execution_step_result(execution_id varchar(64),step_id varchar(64),attempt int,status varchar(24))");
    fixture.jdbc.execute(
        "CREATE TABLE ai_execution_task(id varchar(64),project_id varchar(64),name varchar(255))");
    fixture.jdbc.execute(
        "CREATE TABLE ai_execution_attempt(id varchar(64),task_id varchar(64),status"
            + " varchar(24),start_time bigint,finish_time bigint,executor_id varchar(64))");
    fixture.jdbc.execute(
        "CREATE TABLE functional_case(id varchar(64),project_id varchar(64),name"
            + " varchar(255),deleted int)");
    fixture.jdbc.execute(
        "CREATE TABLE agent_case_submission(id varchar(64),project_id varchar(64),case_id"
            + " varchar(64),result varchar(24),create_time bigint,gate_status varchar(24),user_id"
            + " varchar(64))");
    fixture.jdbc.update(
        "INSERT INTO ai_execution_task VALUES('task-a','p','任务A'),('task-b','p','任务B')");
    fixture.jdbc.update(
        "INSERT INTO ai_execution_attempt"
            + " VALUES('attempt-a','task-a','RUNNING',100,NULL,'e'),('attempt-b','task-b','FAILED',100,101,'e')");
    fixture.jdbc.update("INSERT INTO functional_case VALUES('case','p','用例',0)");
    fixture.jdbc.update(
        "INSERT INTO agent_case_submission"
            + " VALUES('submit-a','p','case','SUCCESS',100,'ACCEPTED','actor'),('submit-b','p','case','FAILED',100,'ACCEPTED','actor')");
    fixture.jdbc.update("UPDATE external_executor_session SET create_time=100 WHERE id=?", id);
    fixture.service.connect("p", "executor", "legacy-two");
    fixture.jdbc.update("UPDATE external_executor_session SET create_time=100");
    var access =
        (AgentBusinessAccess)
            org.springframework.test.util.ReflectionTestUtils.getField(runs, "access");
    when(access.userHasPermission("actor", "p", "FUNCTIONAL_CASE:READ")).thenReturn(true);
    var seen = new LinkedHashSet<String>();
    String cursor = "";
    int pages = 0;
    do {
      var page =
          runs.list(
              "p", Map.of("size", 2, "cursor", cursor, "createdAfter", 100, "createdBefore", 100));
      for (var row : (List<Map<String, Object>>) page.get("items"))
        assertTrue(seen.add(row.get("sourceType") + ":" + row.get("id")));
      cursor = (String) page.get("nextCursor");
      pages++;
      if (!(boolean) page.get("hasMore")) break;
    } while (pages < 10);
    assertEquals(6, seen.size());
    assertEquals(3, pages);
    assertEquals(0, ((List<?>) runs.list("p", Map.of("createdAfter", 101)).get("items")).size());
    assertEquals(2, ((List<?>) runs.list("p", Map.of("status", "FAILED")).get("items")).size());
    var exact = Map.<String,Object>of("sourceType", "TASK", "sourceId", "attempt-b");
    var targeted = (List<?>) runs.list("p", exact).get("items");
    assertEquals(1, targeted.size());
    assertEquals("attempt-b", ((Map<?, ?>) targeted.getFirst()).get("id"));
    fixture.service.event("p", id, "diagnostic", "OBSERVATION", "CHECK", "NONE", "RUNNING", "核查", null);
    fixture.jdbc.update(
        "UPDATE external_executor_event SET error_category='NETWORK' WHERE session_id=? AND request_key='diagnostic'",
        id);
    fixture.jdbc.update(
        "INSERT INTO ai_execution_attempt VALUES(?,'task-a','SUCCESS',100,101,'e')", id);
    for (var type : List.of("TASK", "EXTERNAL_SESSION")) {
      var sameId = (List<?>) runs.list("p", Map.of("sourceType", type, "sourceId", id)).get("items");
      assertEquals(1, sameId.size());
      var health = (Map<?, ?>) ((Map<?, ?>) sameId.getFirst()).get("executionHealth");
      assertEquals(type.equals("TASK") ? "NO_REPORTED_ERROR" : "REPORTED_ISSUE", health.get("state"));
    }
    fixture.jdbc.update("INSERT INTO ai_execution_task VALUES('foreign-task','other','其他')");
    fixture.jdbc.update("INSERT INTO ai_execution_attempt VALUES('outside','foreign-task','FAILED',100,101,'e')");
    for (String missing : List.of("outside", "submit-a", "attempt"))
      assertTrue(((List<?>) runs.list("p", Map.of("sourceType", "TASK", "sourceId", missing)).get("items")).isEmpty());
    assertThrows(RuntimeException.class, () -> runs.list("p", Map.of("sourceId", "attempt-b")));
    assertThrows(RuntimeException.class, () -> runs.list("p", Map.of("sourceType", "TASK", "sourceId", "../id")));
    assertThrows(
        RuntimeException.class, () -> runs.list("p", Map.of("cursor", "not-a-valid-cursor")));
  }

  @Test
  void r24LegacyTerminalRemainsHistoricalAndIsNotGivenFabricatedLifecycle() {
    String legacy = (String) fixture.service.connect("p", "executor", "legacy").get("sessionId");
    fixture.service.event("p", legacy, "legacy-finish", "COMPLETE", "FINISH", "NONE", "PASSED");
    var page = runs.list("p", Map.of("sourceType", "EXTERNAL_SESSION", "size", 100));
    var row =
        ((List<Map<String, Object>>) page.get("items"))
            .stream().filter(v -> legacy.equals(v.get("id"))).findFirst().orElseThrow();
    assertEquals("LEGACY", row.get("phase"));
    assertEquals("UNKNOWN", row.get("outcome"));
    assertThrows(BusinessGovernanceException.class, () -> runs.get("p", legacy));
    assertEquals(
        1, fixture.jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_lifecycle", Integer.class));
  }

  @Test
  void r21PublishedKnowledgeRequiresMatchingReceiptAndSuccessfulVersionReadback() {
    var knowledge = mock(BusinessKnowledgeService.class);
    org.springframework.test.util.ReflectionTestUtils.setField(runs, "knowledge", knowledge);
    when(knowledge.requestStatus("p", "PUBLISH", "unknown"))
        .thenReturn(Map.of("status", "NOT_FOUND"));
    when(knowledge.requestStatus("p", "PUBLISH", "published"))
        .thenReturn(Map.of("assetId", "asset", "versionId", "version"));
    var input =
        new LinkedHashMap<String, Object>(
            Map.of(
                "state",
                "PUBLISHED",
                "reason",
                "真实变更",
                "assetId",
                "asset",
                "versionId",
                "version",
                "publicationRequestId",
                "unknown"));
    assertThrows(RuntimeException.class, () -> change("KNOWLEDGE", "fake", input));
    input.put("publicationRequestId", "published");
    when(knowledge.knowledge("p", "asset", "version"))
        .thenThrow(new BusinessGovernanceException("VERSION_UNAVAILABLE", "版本暂不可读"));
    assertThrows(RuntimeException.class, () -> change("KNOWLEDGE", "unreadable", input));
    assertEquals("NOT_ASSESSED", ((Map<?, ?>) getRun().get("knowledge")).get("state"));
    doReturn(Map.of("assetId", "asset", "versionId", "version"))
        .when(knowledge)
        .knowledge("p", "asset", "version");
    change("KNOWLEDGE", "readable", input);
    assertEquals("PUBLISHED", ((Map<?, ?>) getRun().get("knowledge")).get("state"));
    assertEquals("UNKNOWN", getRun().get("outcome"));
  }

  @Test
  void r25MalformedHttpQueryIsValidationErrorRatherThanServerFailure() throws Exception {
    http.perform(get("/execution-runs").param("projectId", "p").param("size", "abc"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.data.code").value("VALIDATION_ERROR"));
    http.perform(get("/execution-runs").param("projectId", "p").param("createdAfter", "not-a-time"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.data.traceId").isNotEmpty());
  }

  @Test
  void r25HttpListRejectsFractionalPageSizeLikeNativeContract() throws Exception {
    http.perform(
            post("/execution-runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"action\":\"LIST\",\"projectId\":\"p\",\"sourceType\":\"EXTERNAL_SESSION\",\"size\":1.5}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void r20KnowledgeCandidateMustRecordBaselineAndApplicableEnvironment() {
    var candidate =
        new LinkedHashMap<String, Object>(
            Map.of(
                "state",
                "CANDIDATE",
                "reason",
                "稳定流程变更",
                "difference",
                "新增校验入口",
                "basis",
                "本次已验证的检查点"));
    assertThrows(
        BusinessGovernanceException.class,
        () -> change("KNOWLEDGE", "incomplete-candidate", candidate));
    assertEquals("NOT_ASSESSED", ((Map<?, ?>) getRun().get("knowledge")).get("state"));
    candidate.put("baseline", Map.of("newKnowledge", true));
    candidate.put("environment", "隔离测试环境 / 应用v1");
    change("KNOWLEDGE", "complete-candidate", candidate);
    assertEquals(
        candidate.get("baseline"), ((Map<?, ?>) getRun().get("knowledge")).get("baseline"));
    assertEquals(
        candidate.get("environment"), ((Map<?, ?>) getRun().get("knowledge")).get("environment"));
    candidate.put("state", "FAILED");
    candidate.put("reason", "发布服务暂不可用");
    change("KNOWLEDGE", "candidate-failed", candidate);
    assertEquals(
        candidate.get("baseline"), ((Map<?, ?>) getRun().get("knowledge")).get("baseline"));
    assertEquals(
        "CANDIDATE",
        ((Map<?, ?>) runs.operationReceipt("p", id, "complete-candidate").get("data"))
            .get("state"));
    assertEquals("UNKNOWN", getRun().get("outcome"));
  }

  @Test
  void r27RetestRejectsForeignOrMissingPreviousRunAndConflictingReplay() {
    assertThrows(
        RuntimeException.class,
        () -> runs.start("p", "executor", "foreign-retest", "重新测试", "missing"));
    assertEquals(
        1,
        fixture.jdbc.queryForObject(
            "SELECT COUNT(*) FROM external_executor_session", Integer.class));
    var retest = runs.start("p", "executor", "retest", "重新测试", id);
    assertEquals(
        retest.get("sessionId"),
        runs.start("p", "executor", "retest", "重新测试", id).get("sessionId"));
    assertThrows(RuntimeException.class, () -> runs.start("p", "executor", "retest", "重新测试"));
    assertEquals(
        2,
        fixture.jdbc.queryForObject(
            "SELECT COUNT(*) FROM external_executor_session", Integer.class));
  }
}
