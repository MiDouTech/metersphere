package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** R24: upgrade a real legacy session/event without inventing lifecycle or historical sequence. */
@EnabledIfSystemProperty(named = "run.mysql", matches = "true")
class AgentRunMigrationRequirementMySqlTests {
  @Test
  void legacyDataSurvivesUpgradeAndOldInsertShapeStillWorks() throws Exception {
    var fixture = new AgentRunRequirementMySqlTests().newFixture();
    fixture.setup();
    try {
      var jdbc = fixture.jdbc;
      jdbc.execute("DROP TABLE agent_run_operation,agent_run_submission,agent_run_lifecycle");
      jdbc.execute(
          "ALTER TABLE external_executor_event DROP INDEX uk_executor_event_sequence, DROP COLUMN"
              + " event_sequence");
      String session = fixture.connect();
      String oldInsert =
          "INSERT INTO"
              + " external_executor_event(id,session_id,request_key,event_type,stage,error_category,outcome,summary,create_time)"
              + " VALUES(?,?,?,'OBSERVATION','CHECK','NONE','RUNNING','原始历史事实',1)";
      jdbc.update(oldInsert, "legacy-event", session, "legacy-key");
      Path root = Path.of("").toAbsolutePath();
      while (!Files.exists(root.resolve("frontend"))) root = root.getParent();
      for (String sql :
          Files.readString(
                  root.resolve(
                      "backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_171__agent_run_lifecycle.sql"))
              .split(";")) if (!sql.isBlank()) jdbc.execute(sql);
      assertNull(
          jdbc.queryForObject(
              "SELECT event_sequence FROM external_executor_event WHERE id='legacy-event'",
              Long.class));
      assertEquals(
          "原始历史事实",
          jdbc.queryForObject(
              "SELECT summary FROM external_executor_event WHERE id='legacy-event'", String.class));
      assertEquals(
          0, jdbc.queryForObject("SELECT COUNT(*) FROM agent_run_lifecycle", Integer.class));
      fixture.service.event(
          "p", session, "after-upgrade", "OBSERVATION", "CHECK", "NONE", "RUNNING");
      assertEquals(
          1L,
          jdbc.queryForObject(
              "SELECT event_sequence FROM external_executor_event WHERE"
                  + " request_key='after-upgrade'",
              Long.class));
      jdbc.update(oldInsert, "old-client-event", session, "old-client-key");
      assertNull(
          jdbc.queryForObject(
              "SELECT event_sequence FROM external_executor_event WHERE id='old-client-event'",
              Long.class));
      assertEquals(
          3, jdbc.queryForObject("SELECT COUNT(*) FROM external_executor_event", Integer.class));
    } finally {
      fixture.cleanup();
    }
  }
}
