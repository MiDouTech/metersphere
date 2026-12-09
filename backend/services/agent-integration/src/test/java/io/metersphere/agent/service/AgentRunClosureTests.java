package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class AgentRunClosureTests extends AgentRunLifecycleTests {
  @Test
  void historicalRowsSurviveAdditiveMigrationWithoutInventedAssessment() throws Exception {
    jdbc.execute("DROP TABLE agent_run_knowledge_job");
    jdbc.execute("DROP TABLE agent_run_checkpoint");
    jdbc.execute("ALTER TABLE agent_run_lifecycle DROP COLUMN wait_json");
    jdbc.execute("ALTER TABLE agent_run_lifecycle DROP COLUMN checkpoint_id");
    jdbc.update(
        "INSERT INTO agent_run_lifecycle(session_id,title,phase,outcome,scope_json,revision)"
            + " VALUES('historical','旧执行事实','TERMINAL','FAILED','[]',7)");
    java.nio.file.Path root = java.nio.file.Path.of("").toAbsolutePath();
    while (!java.nio.file.Files.exists(root.resolve("backend/framework/domain")))
      root = root.getParent();
    for (String sql :
        java.nio.file.Files.readString(
                root.resolve(
                    "backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_172__agent_run_closure.sql"))
            .split(";")) if (!sql.isBlank()) jdbc.execute(sql);
    var row = jdbc.queryForMap("SELECT * FROM agent_run_lifecycle WHERE session_id='historical'");
    assertEquals("FAILED", row.get("outcome"));
    assertEquals(7, ((Number) row.get("revision")).intValue());
    assertNull(row.get("knowledge_json"));
    assertEquals(
        0, jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_knowledge_job", Integer.class));
  }

  @Test
  void browserOwnerMayQueueHistoricalAssessmentButAnotherActorCannot() {
    start();
    finish(
        "p",
        "s",
        "cancel",
        Map.of("outcome", "CANCELED", "reason", "取消", "retention", "未操作", "results", List.of()));
    jdbc.update("DELETE FROM agent_run_knowledge_job WHERE session_id='s'");
    jdbc.update("UPDATE agent_run_lifecycle SET knowledge_json=NULL WHERE session_id='s'");
    var global = org.mockito.Mockito.mock(GlobalAssetAccess.class);
    var access = org.mockito.Mockito.mock(AgentBusinessAccess.class);
    org.mockito.Mockito.when(global.authorize("p", "BUSINESS_ASSET:WRITE"))
        .thenReturn(new GlobalAssetAccess.Scope("org", "other"));
    org.mockito.Mockito.when(
            access.userHasPermission(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq("p"),
                org.mockito.ArgumentMatchers.eq("AI_EXECUTION:RUN")))
        .thenReturn(true);
    org.springframework.test.util.ReflectionTestUtils.setField(service, "global", global);
    org.springframework.test.util.ReflectionTestUtils.setField(service, "access", access);
    io.metersphere.agent.security.AgentTokenContext.clear();
    assertThrows(
        RuntimeException.class,
        () -> action("KNOWLEDGE_RETRY", "other-user", Map.of("expectedRevision", 2)));
    assertEquals(
        0, jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_knowledge_job", Integer.class));
    org.mockito.Mockito.when(global.authorize("p", "BUSINESS_ASSET:WRITE"))
        .thenReturn(new GlobalAssetAccess.Scope("org", "u"));
    assertEquals(
        "PENDING", action("KNOWLEDGE_RETRY", "owner", Map.of("expectedRevision", 2)).get("state"));
    action("KNOWLEDGE_RETRY", "owner", Map.of("expectedRevision", 2));
    assertEquals(
        1, jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_knowledge_job", Integer.class));
  }

  @Test
  void activeCheckpointCannotBeReplacedOrBypassedThroughPreparation() {
    start();
    update("p", "s", "scope-before-execution", Map.of("phase", "PREPARING", "scope", List.of("a")));
    action(
        "CHECKPOINT",
        "unknown",
        Map.of(
            "expectedRevision",
            2,
            "completed",
            List.of(),
            "nextStep",
            "a",
            "unknownOperations",
            List.of("original-payment"),
            "reason",
            "核对中"));
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            action(
                "CHECKPOINT",
                "erase",
                Map.of(
                    "expectedRevision",
                    3,
                    "completed",
                    List.of(),
                    "nextStep",
                    "a",
                    "unknownOperations",
                    List.of(),
                    "reason",
                    "替换")));
    assertThrows(
        BusinessGovernanceException.class,
        () -> update("p", "s", "back-to-preparing", Map.of("phase", "PREPARING")));
    var recovered =
        action(
            "RECOVER",
            "verified",
            Map.of(
                "expectedRevision",
                3,
                "checkpointId",
                "unknown",
                "conditionsVerified",
                true,
                "resolvedOperations",
                List.of(Map.of("requestId", "original-payment", "resolution", "已查原单真实结果"))));
    assertEquals("EXECUTING", recovered.get("phase"));
    assertNotNull(
        jdbc.queryForObject(
            "SELECT execution_started_at FROM agent_run_lifecycle WHERE session_id='s'",
            Long.class));
    assertNull(
        jdbc.queryForObject(
            "SELECT checkpoint_id FROM agent_run_lifecycle WHERE session_id='s'", String.class));
  }

  @Test
  void expiredClaimReplayCannotReactivateOldLeaseGenerationOrConsumeBudget() {
    start();
    finish(
        "p",
        "s",
        "cancel",
        Map.of("outcome", "CANCELED", "reason", "取消", "retention", "未操作", "results", List.of()));
    action("KNOWLEDGE_CLAIM", "old-generation", Map.of());
    jdbc.update("UPDATE agent_run_knowledge_job SET lease_expires_at=1 WHERE session_id='s'");
    assertThrows(
        BusinessGovernanceException.class,
        () -> action("KNOWLEDGE_CLAIM", "old-generation", Map.of()));
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT attempts FROM agent_run_knowledge_job WHERE session_id='s'", Integer.class));
    action("KNOWLEDGE_CLAIM", "new-generation", Map.of());
    assertThrows(
        BusinessGovernanceException.class,
        () -> action("KNOWLEDGE_HEARTBEAT", "old-heartbeat", Map.of("leaseId", "old-generation")));
    assertEquals(
        2,
        jdbc.queryForObject(
            "SELECT attempts FROM agent_run_knowledge_job WHERE session_id='s'", Integer.class));
  }

  @Test
  void expiredFinalLeaseIsReportedAsFailedInsteadOfProcessingForever() {
    start();
    finish(
        "p",
        "s",
        "cancel",
        Map.of("outcome", "CANCELED", "reason", "取消", "retention", "未操作", "results", List.of()));
    action("KNOWLEDGE_CLAIM", "claim", Map.of());
    jdbc.update(
        "UPDATE agent_run_knowledge_job SET attempts=5,lease_expires_at=1 WHERE session_id='s'");
    var job = (Map<?, ?>) service.get("p", "s").get("knowledgeJob");
    assertEquals("FAILED", job.get("state"));
    assertEquals("LEASE_EXPIRED", job.get("errorCategory"));
  }

  @Test
  void enqueueFailureRollsBackTerminalAndCanBeRetried() {
    start();
    update("p", "s", "freeze", Map.of("phase", "EXECUTING", "scope", List.of("a")));
    jdbc.execute("DROP TABLE agent_run_knowledge_job");
    assertThrows(
        RuntimeException.class,
        () ->
            finish(
                "p",
                "s",
                "end",
                Map.of(
                    "outcome",
                    "SUCCESS",
                    "retention",
                    "保留",
                    "results",
                    List.of(Map.of("key", "a", "result", "PASS", "actual", "通过")))));
    assertEquals(
        "EXECUTING",
        jdbc.queryForObject(
            "SELECT phase FROM agent_run_lifecycle WHERE session_id='s'", String.class));
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM agent_run_operation WHERE request_id='end'", Integer.class));
  }

  @Test
  void submissionsShowParentKnowledgeAndNeverPresentSubmitterAsExecutor() {
    start();
    service.assess(
        "p", "s", "assess", Map.of("expectedRevision", 1, "state", "NO_CHANGE", "reason", "仅实例变化"));
    jdbc.execute(
        "CREATE TABLE functional_case(id varchar(64),project_id varchar(64),name"
            + " varchar(255),deleted int)");
    jdbc.execute(
        "CREATE TABLE agent_case_submission(id varchar(64),project_id varchar(64),case_id"
            + " varchar(64),result varchar(24),create_time bigint,gate_status varchar(24),user_id"
            + " varchar(64))");
    jdbc.update("INSERT INTO functional_case VALUES('case','p','示例用例',0)");
    jdbc.update(
        "INSERT INTO agent_case_submission"
            + " VALUES('submission','p','case','SUCCESS',100,'ACCEPTED','u')");
    jdbc.update("INSERT INTO agent_run_submission VALUES('submission','s',100)");
    var global = org.mockito.Mockito.mock(GlobalAssetAccess.class);
    org.mockito.Mockito.when(global.context("p"))
        .thenReturn(new GlobalAssetAccess.Scope("org", "u"));
    var access = org.mockito.Mockito.mock(AgentBusinessAccess.class);
    org.mockito.Mockito.when(
            access.userHasPermission(
                org.mockito.ArgumentMatchers.eq("u"),
                org.mockito.ArgumentMatchers.eq("p"),
                org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(true);
    org.springframework.test.util.ReflectionTestUtils.setField(service, "global", global);
    org.springframework.test.util.ReflectionTestUtils.setField(service, "access", access);
    var row =
        (Map<?, ?>)
            ((List<?>) service.list("p", Map.of("sourceType", "SUBMISSION")).get("items"))
                .getFirst();
    assertEquals("NO_CHANGE", row.get("knowledgeState"));
    assertEquals("u", row.get("submittedBy"));
    assertNull(row.get("executorId"));
    jdbc.update("UPDATE external_executor_session SET token_id='other' WHERE id='s'");
    row =
        (Map<?, ?>)
            ((List<?>) service.list("p", Map.of("sourceType", "SUBMISSION")).get("items"))
                .getFirst();
    assertEquals("UNLINKED", row.get("knowledgeState"));
  }

  Map<String, Object> action(String action, String request, Map<String, Object> data) {
    return service.manage(
        Map.of(
            "action",
            action,
            "projectId",
            "p",
            "sessionId",
            "s",
            "requestId",
            request,
            "data",
            data));
  }

  @Test
  void knowledgeLeaseIsExclusiveAndAssessmentNeedsItsGeneration() {
    start();
    finish(
        "p",
        "s",
        "cancel",
        Map.of("outcome", "CANCELED", "reason", "取消", "retention", "未操作", "results", List.of()));
    var claim = action("KNOWLEDGE_CLAIM", "claim-one", Map.of());
    assertEquals("PROCESSING", claim.get("state"));
    assertThrows(
        BusinessGovernanceException.class, () -> action("KNOWLEDGE_CLAIM", "claim-two", Map.of()));
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            service.assess(
                "p",
                "s",
                "without-lease",
                Map.of("expectedRevision", 2, "state", "NO_CHANGE", "reason", "未变化")));
    var result =
        service.assess(
            "p",
            "s",
            "assessment",
            Map.of(
                "expectedRevision",
                2,
                "state",
                "NO_CHANGE",
                "reason",
                "无稳定知识",
                "assessmentVersion",
                2,
                "basis",
                "仅取消准备工作",
                "assessedScope",
                List.of("准备"),
                "leaseId",
                "claim-one"));
    assertEquals("NO_CHANGE", ((Map<?, ?>) result.get("knowledge")).get("state"));
  }

  @Test
  void checkpointRejectsUnknownOperationsUntilRecoveryIsExplicitlyResolved() {
    start();
    update("p", "s", "freeze", Map.of("phase", "EXECUTING", "scope", List.of("a", "b")));
    var cp =
        action(
            "CHECKPOINT",
            "cp",
            Map.of(
                "expectedRevision",
                2,
                "completed",
                List.of("a"),
                "nextStep",
                "b",
                "unknownOperations",
                List.of("payment-request"),
                "reason",
                "响应丢失"));
    assertEquals("WAITING", cp.get("phase"));
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            action(
                "RECOVER",
                "unsafe",
                Map.of("expectedRevision", 3, "checkpointId", "cp", "conditionsVerified", true)));
    var recovered =
        action(
            "RECOVER",
            "safe",
            Map.of(
                "expectedRevision",
                3,
                "checkpointId",
                "cp",
                "conditionsVerified",
                true,
                "resolvedOperations",
                List.of(Map.of("requestId", "payment-request", "resolution", "已查询原请求且未重复操作"))));
    assertEquals("EXECUTING", recovered.get("phase"));
  }

  @Test
  void finishReliablyQueuesAssessmentAndPreservesMixedCounts() {
    start();
    update("p", "s", "freeze", Map.of("phase", "EXECUTING", "scope", List.of("a", "b", "c")));
    var body =
        Map.<String, Object>of(
            "outcome",
            "FAILED",
            "retention",
            "保留",
            "results",
            List.of(
                Map.of("key", "a", "result", "PASS", "actual", "通过"),
                Map.of("key", "b", "result", "FAIL", "actual", "差异"),
                Map.of("key", "c", "result", "NOT_EXECUTED", "actual", "未执行", "reason", "等待登录")));
    var run = finish("p", "s", "end", body);
    assertEquals("PENDING", ((Map<?, ?>) run.get("knowledge")).get("state"));
    assertEquals(
        Map.of("total", 3, "passed", 1, "failed", 1, "notExecuted", 1), run.get("resultSummary"));
    finish("p", "s", "end", body);
    assertEquals(
        1, jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_knowledge_job", Integer.class));
  }

  @Test
  void independentHeartbeatDoesNotChangeRevisionOrReviveTerminal() {
    start();
    service.manage(
        Map.of("action", "HEARTBEAT", "projectId", "p", "sessionId", "s", "requestId", "beat"));
    assertEquals(1, service.get("p", "s").get("revision"));
    assertTrue(
        jdbc.queryForObject(
                "SELECT heartbeat_at FROM external_executor_session WHERE id='s'", Long.class)
            > 0);
    finish(
        "p",
        "s",
        "cancel",
        Map.of("outcome", "CANCELED", "reason", "取消", "retention", "未操作", "results", List.of()));
    assertThrows(
        BusinessGovernanceException.class,
        () ->
            service.manage(
                Map.of(
                    "action",
                    "HEARTBEAT",
                    "projectId",
                    "p",
                    "sessionId",
                    "s",
                    "requestId",
                    "late")));
  }
}
