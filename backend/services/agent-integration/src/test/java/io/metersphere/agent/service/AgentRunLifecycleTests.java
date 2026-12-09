package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class AgentRunLifecycleTests {
  @Test
  void databaseFailureRetainsSafeSqlStateAndRunIdentityWithoutRawSql() {
    start();
    jdbc.execute("DROP TABLE agent_run_operation");
    var logger =
        (ch.qos.logback.classic.Logger)
            org.slf4j.LoggerFactory.getLogger(AgentRunLifecycleService.class);
    var appender =
        new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThrows(
          RuntimeException.class,
          () ->
              service.manage(
                  Map.of(
                      "action",
                      "UPDATE",
                      "projectId",
                      "p",
                      "sessionId",
                      "s",
                      "requestId",
                      "database-fault",
                      "data",
                      Map.of("expectedRevision", 1, "phase", "PREPARING"))));
      String logs =
          appender.list.stream()
              .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
              .collect(java.util.stream.Collectors.joining("\n"));
      assertTrue(logs.contains("sessionId=s"));
      assertTrue(logs.contains("sqlState=42"));
      assertFalse(logs.contains("SELECT action,request_hash"));
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
  }

  @Test
  void knowledgeRevisionIsCheckedAndPriorAssessmentCanBeReadIndependently() {
    start();
    service.assess(
        "p",
        "s",
        "knowledge-one",
        Map.of("expectedRevision", 1, "state", "NO_CHANGE", "reason", "规则无变化"));
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            service.assess(
                "p",
                "s",
                "stale-knowledge",
                Map.of("expectedRevision", 1, "state", "FAILED", "reason", "旧快照")));
    service.assess(
        "p",
        "s",
        "knowledge-two",
        Map.of(
            "expectedRevision",
            2,
            "state",
            "CANDIDATE",
            "reason",
            "发现差异",
            "difference",
            "入口变化",
            "basis",
            "本轮实际观察",
            "environment", "隔离测试环境v1",
            "baseline", Map.of("newKnowledge",true)));
    var first = service.operationReceipt("p", "s", "knowledge-one");
    assertEquals("NO_CHANGE", ((Map<?, ?>) first.get("data")).get("state"));
    assertEquals("CANDIDATE", ((Map<?, ?>) service.get("p", "s").get("knowledge")).get("state"));
    assertEquals("UNKNOWN", service.operationReceipt("p", "s", "never-recorded").get("status"));
  }

  final Map<String, Object> requestRevisions = new HashMap<>();

  Map<String, Object> versioned(String request, Map<String, Object> data) {
    var body = new LinkedHashMap<>(data);
    body.putIfAbsent(
        "expectedRevision",
        requestRevisions.computeIfAbsent(request, k -> service.get("p", "s").get("revision")));
    return body;
  }

  Map<String, Object> update(String project, String id, String request, Map<String, Object> data) {
    return service.update(project, id, request, versioned("UPDATE:" + request, data));
  }

  Map<String, Object> finish(String project, String id, String request, Map<String, Object> data) {
    return service.finish(project, id, request, versioned("FINISH:" + request, data));
  }

  @Test
  void changingOperationsRequireExpectedRevision() {
    start();
    assertThrows(
        BusinessGovernanceException.class,
        () -> service.update("p", "s", "missing", Map.of("phase", "PREPARING")));
  }

  @Test
  void waitingCannotEraseExecutionHistoryOrReplaceFrozenMaterials() {
    start();
    update(
        "p",
        "s",
        "execute",
        Map.of(
            "phase",
            "EXECUTING",
            "scope",
            List.of("one"),
            "materials",
            List.of(Map.of("id", "req", "version", "v1"))));
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            update(
                "p",
                "s",
                "replace",
                Map.of(
                    "phase",
                    "WAITING",
                    "reason",
                    "等待登录",
                    "materials",
                    List.of(Map.of("id", "req", "version", "v2")))));
    update("p", "s", "wait", Map.of("phase", "WAITING", "reason", "等待登录"));
    assertThrows(
        BusinessGovernanceException.class,
        () -> update("p", "s", "regress", Map.of("phase", "PREPARING")));
  }

  @Test
  void staleFinishCannotEndNewerExecutionSnapshot() {
    start();
    update("p", "s", "scope", Map.of("phase", "EXECUTING", "scope", List.of("one")));
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            finish(
                "p",
                "s",
                "stale",
                Map.of(
                    "expectedRevision",
                    1,
                    "outcome",
                    "SUCCESS",
                    "results",
                    List.of(Map.of("key", "one", "result", "PASS", "actual", "通过")),
                    "retention",
                    "保留")));
    assertEquals("UNKNOWN", service.get("p", "s").get("outcome"));
  }

  @Test
  void failureDiagnosticsContainOnlySafeRunRequestAndActionIdentity() {
    start();
    var logger =
        (ch.qos.logback.classic.Logger)
            org.slf4j.LoggerFactory.getLogger(AgentRunLifecycleService.class);
    var appender =
        new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThrows(
          BusinessGovernanceException.class,
          () ->
              service.manage(
                  Map.of(
                      "action",
                      "UPDATE",
                      "projectId",
                      "p",
                      "sessionId",
                      "s",
                      "requestId",
                      "diagnostic",
                      "data",
                      Map.of("phase", "WAITING"))));
      String logs =
          appender.list.stream()
              .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
              .collect(java.util.stream.Collectors.joining("\n"));
      assertTrue(logs.contains("sessionId=s"));
      assertTrue(logs.contains("requestId=diagnostic"));
      assertTrue(logs.contains("action=UPDATE"));
      assertFalse(logs.contains("password="));
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
  }

  JdbcTemplate jdbc;
  AgentRunLifecycleService service;
  ExternalExecutorService external;

  javax.sql.DataSource database() {
    return new DriverManagerDataSource(
        "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "sa",
        "");
  }

  @BeforeEach
  void setup() throws Exception {
    jdbc = new JdbcTemplate(database());
    jdbc.execute(
        "CREATE TABLE external_executor_session(id varchar(64) primary key,project_id"
            + " varchar(64),actor_id varchar(64),token_id varchar(64),executor_id"
            + " varchar(64),status varchar(24),heartbeat_at bigint,create_time bigint)");
    jdbc.update("INSERT INTO external_executor_session VALUES('s','p','u','t','e','RUNNING',0,1)");
    jdbc.execute("CREATE TABLE external_executor_event(id varchar(64),session_id varchar(64),event_type varchar(32),stage varchar(64),error_category varchar(64),outcome varchar(24),summary varchar(2000),create_time bigint)");
    jdbc.execute(
        "CREATE TABLE agent_execution_archive(id varchar(64),source_type varchar(32),run_id"
            + " varchar(64),state varchar(32))");
    Path root = Path.of("").toAbsolutePath();
    while (!Files.exists(root.resolve("backend/framework/domain"))) root = root.getParent();
    for (String sql :
        Files.readString(
                root.resolve(
                    "backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_171__agent_run_lifecycle.sql"))
            .split(";")) if (!sql.isBlank()) jdbc.execute(sql);
    external = mock(ExternalExecutorService.class);
    for(String sql:Files.readString(root.resolve("backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_172__agent_run_closure.sql")).split(";"))if(!sql.isBlank())jdbc.execute(sql);
    when(external.connect("p", "e", "start")).thenReturn(Map.of("sessionId", "s"));
    when(external.monitor("p", "s")).thenReturn(Map.of("events", List.of()));
    service =
        BusinessAssetTransactionProxy.wrap(new AgentRunLifecycleService(jdbc, external), jdbc);
    var token = new AgentToken();
    token.setId("t");
    token.setUserId("u");
    AgentTokenContext.set(token);
  }

  @AfterEach
  void clean() {
    AgentTokenContext.clear();
  }

  Map<String, Object> start() {
    return service.start("p", "e", "start", "云店测试");
  }

  @Test
  void startIsIdempotentAndTitleCannotBeOverwritten() {
    assertEquals("PREPARING", start().get("phase"));
    start();
    assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_lifecycle", Integer.class));
    assertThrows(
        BusinessGovernanceException.class, () -> service.start("p", "e", "start", "different"));
  }

  @Test
  void scopeMustBeFrozenAndCoveredBeforeSuccess() {
    start();
    update("p", "s", "scope", Map.of("phase", "EXECUTING", "scope", List.of("one", "two")));
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            finish(
                "p",
                "s",
                "finish",
                Map.of(
                    "outcome",
                    "SUCCESS",
                    "results",
                    List.of(Map.of("key", "one", "result", "PASS", "actual", "通过")),
                    "retention",
                    "保留测试数据")));
    assertEquals("EXECUTING", service.get("p", "s").get("phase"));
    var body =
        Map.<String, Object>of(
            "outcome",
            "FAILED",
            "results",
            List.of(
                Map.of("key", "one", "result", "PASS", "actual", "通过"),
                Map.of("key", "two", "result", "FAIL", "actual", "授权失败")),
            "retention",
            "保留测试数据");
    assertEquals("TERMINAL", finish("p", "s", "finish", body).get("phase"));
    assertEquals("FAILED", finish("p", "s", "finish", body).get("outcome"));
    assertThrows(
        BusinessGovernanceException.class,
        () -> update("p", "s", "late", Map.of("phase", "EXECUTING")));
  }

  @Test
  void disconnectionDoesNotCreateVerdictAndOtherTokenCannotWrite() {
    start();
    assertEquals("UNKNOWN", service.get("p", "s").get("outcome"));
    AgentTokenContext.get().setId("other");
    assertThrows(
        RuntimeException.class, () -> update("p", "s", "wrong", Map.of("phase", "EXECUTING")));
  }

  @Test
  void requestConflictAndMissingBlockedReasonAreRejected() {
    start();
    update("p", "s", "wait", Map.of("phase", "WAITING", "reason", "等待登录"));
    assertThrows(
        BusinessGovernanceException.class,
        () -> update("p", "s", "wait", Map.of("phase", "WAITING", "reason", "changed")));
    assertThrows(
        BusinessGovernanceException.class,
        () -> update("p", "s", "empty", Map.of("phase", "WAITING")));
  }

  @Test
  void listHasNoAssetDependencyAndTokenCannotSeeOtherExecutor() {
    start();
    jdbc.update(
        "INSERT INTO external_executor_session"
            + " VALUES('other','p','u','another','hidden','RUNNING',0,1)");
    var global = mock(GlobalAssetAccess.class);
    when(global.context("p")).thenReturn(new GlobalAssetAccess.Scope("org", "u"));
    var access = mock(AgentBusinessAccess.class);
    when(access.userHasPermission("u", "p", "AI_EXECUTION:READ")).thenReturn(true);
    when(access.userHasPermission("u", "p", "BUSINESS_ASSET:READ")).thenReturn(true);
    org.springframework.test.util.ReflectionTestUtils.setField(service, "global", global);
    org.springframework.test.util.ReflectionTestUtils.setField(service, "access", access);
    var listed = service.list("p", Map.of("sourceType", "EXTERNAL_SESSION", "size", 1));
    assertEquals(1, ((List<?>) listed.get("items")).size());
    assertFalse((boolean) listed.get("hasMore"));
    assertFalse(listed.toString().contains("hidden"));
    assertTrue(listed.toString().contains("DISCONNECTED"));
  }

  @Test
  void successCannotHideFailuresOrUnexecutedScope() {
    start();
    update("p", "s", "scope", Map.of("phase", "EXECUTING", "scope", List.of("one")));
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            finish(
                "p",
                "s",
                "bad",
                Map.of(
                    "outcome",
                    "SUCCESS",
                    "retention",
                    "保留",
                    "results",
                    List.of(
                        Map.of(
                            "key",
                            "one",
                            "result",
                            "NOT_EXECUTED",
                            "actual",
                            "未执行",
                            "reason",
                            "环境不可达")))));
    assertEquals("UNKNOWN", service.get("p", "s").get("outcome"));
  }

  @Test
  void preparationMayBeCanceledWithoutInventingTestScope() {
    start();
    var result =
        finish(
            "p",
            "s",
            "cancel",
            Map.of(
                "outcome",
                "CANCELED",
                "results",
                List.of(),
                "retention",
                "尚未操作业务数据",
                "reason",
                "用户取消测试"));
    assertEquals("CANCELED", result.get("outcome"));
    assertEquals(List.of(), result.get("scope"));
  }

  @Test
  void linkedSubmissionMustBelongToSameProjectTokenAndRun() {
    start();
    jdbc.execute(
        "CREATE TABLE agent_case_submission(id varchar(64),project_id varchar(64),token_id"
            + " varchar(64),user_id varchar(64),gate_status varchar(24))");
    jdbc.update(
        "INSERT INTO agent_case_submission"
            + " VALUES('good','p','t','u','ACCEPTED'),('wrong','other','t','u','ACCEPTED')");
    service.link("p", "s", "link", Map.of("submissionId", "good"));
    assertThrows(
        RuntimeException.class,
        () -> service.link("p", "s", "bad-link", Map.of("submissionId", "wrong")));
    assertEquals(
        1, jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_submission", Integer.class));
  }
}
