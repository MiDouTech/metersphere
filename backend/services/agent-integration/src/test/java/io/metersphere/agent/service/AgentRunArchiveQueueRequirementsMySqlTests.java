package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.functional.mapper.AiSourceDocumentMapper;
import io.metersphere.project.service.FileMetadataService;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;

/** R17: actual scheduled discovery/drain with a failing external file store, then recovery. */
@EnabledIfSystemProperty(named = "run.mysql", matches = "true")
class AgentRunArchiveQueueRequirementsMySqlTests {
  @Test
  void automaticArchiveFailureExhaustionAndRetryNeverRerunOrChangeVerdict() throws Exception {
    var test = new AgentRunRequirementMySqlTests();
    test.prepare();
    test.scenario="R17:automaticArchiveFailureExhaustionAndRetryNeverRerunOrChangeVerdict";
    try {
      var jdbc = test.fixture.jdbc;
      jdbc.execute(
          "ALTER TABLE project ADD deleted boolean DEFAULT false, ADD enable boolean DEFAULT true");
      jdbc.execute("DROP TABLE agent_execution_archive");
      Path root = Path.of("").toAbsolutePath();
      while (!Files.exists(root.resolve("frontend"))) root = root.getParent();
      for (String sql :
          Files.readString(
                  root.resolve(
                      "backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_115__execution_archive.sql"))
              .split(";")) if (!sql.isBlank()) jdbc.execute(sql);
      jdbc.execute(
          "CREATE TABLE ai_execution_task(id varchar(64),create_user varchar(64),finished_at"
              + " bigint,current_execution_id varchar(64),status varchar(24))");
      jdbc.execute(
          "CREATE TABLE agent_case_submission(id varchar(64),user_id varchar(64),create_time"
              + " bigint,gate_status varchar(24))");
      test.execute(List.of("one"));
      test.change(
          "FINISH",
          "finish",
          Map.of(
              "outcome",
              "FAILED",
              "results",
              List.of(test.result("one", "FAIL")),
              "retention",
              "保留失败证据"));
      Object finishedAt = test.getRun().get("finishedAt");
      int eventCount = test.events();
      var archive = new AgentExecutionArchiveService();
      ReflectionTestUtils.setField(archive,"factCipher",new io.metersphere.agent.security.AgentFactCipher());
      var access = mock(AgentBusinessAccess.class);
      when(access.userHasPermission("actor", "p", "AI_EXECUTION:READ")).thenReturn(true);
      var files = mock(FileMetadataService.class);
      var documents = mock(AiSourceDocumentMapper.class);
      var versions = mock(TestAssetVersionService.class);
      var governance = mock(TestAssetGovernanceService.class);
      ReflectionTestUtils.setField(archive, "jdbc", jdbc);
      ReflectionTestUtils.setField(archive, "access", access);
      ReflectionTestUtils.setField(
          archive, "transactions", new DataSourceTransactionManager(jdbc.getDataSource()));
      ReflectionTestUtils.setField(archive, "files", files);
      ReflectionTestUtils.setField(archive, "documents", documents);
      ReflectionTestUtils.setField(archive, "versions", versions);
      ReflectionTestUtils.setField(archive, "governance", governance);
      when(files.transferFileWithId(
              anyString(),
              anyString(),
              anyString(),
              anyString(),
              anyString(),
              anyString(),
              any(byte[].class)))
          .thenThrow(
              new org.springframework.dao.DataAccessResourceFailureException(
                  "private storage message",
                  new java.sql.SQLException("private SQL text", "08006", 9001)));
      AgentTokenContext.clear(); // scheduled work has no inbound Agent Token
      var logger =
          (ch.qos.logback.classic.Logger)
              org.slf4j.LoggerFactory.getLogger(AgentExecutionArchiveService.class);
      var logs =
          new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
      logs.start();
      logger.addAppender(logs);
      String archiveId;
      try {
        archive.drain();
        archiveId =
            jdbc.queryForObject(
                "SELECT id FROM agent_execution_archive WHERE run_id=?", String.class, test.id);
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT attempts FROM agent_execution_archive WHERE id=?",
                Integer.class,
                archiveId));
        jdbc.update(
            "UPDATE agent_execution_archive SET attempts=4,next_attempt=0 WHERE id=?", archiveId);
        archive.drain();
        assertEquals("FAILED", archive.status(archiveId, "actor").get("state"));
      } finally {
        logger.detachAppender(logs);
        logs.stop();
      }
      String diagnostics =
          logs.list.stream()
              .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
              .collect(java.util.stream.Collectors.joining("\n"));
      assertTrue(diagnostics.contains("sqlState=08006"));
      assertTrue(diagnostics.contains("databaseCode=9001"));
      assertFalse(diagnostics.contains("private storage message"));
      assertFalse(diagnostics.contains("private SQL text"));
      assertEquals("FAILED", test.getRun().get("outcome"));
      assertEquals(finishedAt, test.getRun().get("finishedAt"));
      assertEquals(eventCount, test.events());
      assertEquals("PENDING", archive.retry(archiveId, "actor").get("state"));
      doReturn("stored-fixture-file")
          .when(files)
          .transferFileWithId(
              anyString(),
              anyString(),
              anyString(),
              anyString(),
              anyString(),
              anyString(),
              any(byte[].class));
      archive.drain();
      var done = archive.status(archiveId, "actor");
      assertEquals("DONE", done.get("state"));
      assertEquals(archiveId, done.get("documentId"));
      assertNull(done.get("datasetId"));
      assertEquals("FAILED", test.getRun().get("outcome"));
      assertEquals(finishedAt, test.getRun().get("finishedAt"));
      assertEquals(eventCount, test.events());
      archive.drain();
      verify(documents, times(1))
          .insert(any(io.metersphere.functional.domain.AiSourceDocument.class));
      assertEquals(
          1, jdbc.queryForObject("SELECT COUNT(*) FROM agent_execution_archive", Integer.class));
    } finally {
      test.cleanup();
    }
  }
}
