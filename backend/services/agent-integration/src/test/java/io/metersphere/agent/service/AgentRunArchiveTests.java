package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;

class AgentRunArchiveTests extends AgentRunLifecycleTests {
  @Test
  void externalFactsArchiveIdempotentlyAndFailureDoesNotChangeVerdict() throws Exception {
    start();
    update("p", "s", "scope", Map.of("phase", "EXECUTING", "scope", List.of("one"),"materials",List.of(Map.of("id","requirement","version","approved-v1"))));
    finish(
        "p",
        "s",
        "finish",
        Map.of(
            "outcome",
            "SUCCESS",
            "results",
            List.of(Map.of("key", "one", "result", "PASS", "actual", "授权成功")),
            "retention",
            "保留测试数据"));
    jdbc.execute("DROP TABLE agent_execution_archive");
    Path root = Path.of("").toAbsolutePath();
    while (!Files.exists(root.resolve("backend/framework/domain"))) root = root.getParent();
    String migration =
        Files.readString(
            root.resolve(
                "backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_115__execution_archive.sql"));
    jdbc.execute(migration.split(";")[0]);
    jdbc.execute("CREATE TABLE project(id varchar(64),deleted boolean,enable boolean)");
    jdbc.update("INSERT INTO project VALUES('p',false,true)");
    var access = mock(AgentBusinessAccess.class);
    when(access.userHasPermission("u", "p", "AI_EXECUTION:READ")).thenReturn(true);
    var archive = new AgentExecutionArchiveService();
    ReflectionTestUtils.setField(archive, "jdbc", jdbc);
    ReflectionTestUtils.setField(archive, "access", access);
    ReflectionTestUtils.setField(
        archive, "transactions", new DataSourceTransactionManager(jdbc.getDataSource()));
    var first = archive.prepare("EXTERNAL_SESSION", "s", "u", "p");
    var second = archive.prepare("EXTERNAL_SESSION", "s", "u", "p");
    assertEquals(first.get("id"), second.get("id"));
    assertEquals("PENDING", first.get("state"));
    String payload =
        jdbc.queryForObject("SELECT payload FROM agent_execution_archive", String.class);
    assertTrue(payload.contains("授权成功"));
    assertTrue(payload.contains("approved-v1"));
    assertFalse(payload.contains("token_id"));
    jdbc.update("UPDATE agent_execution_archive SET state='FAILED',attempts=6");
    assertEquals("PENDING", archive.retry((String) first.get("id"), "u").get("state"));
    assertEquals("SUCCESS", service.get("p", "s").get("outcome"));
    assertThrows(
        RuntimeException.class,
        () -> archive.prepare("EXTERNAL_SESSION", "s", "u", "other-project"));
  }
}
