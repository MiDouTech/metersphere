package io.metersphere.agent.service;

import java.util.UUID;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Runs the same real transaction/migration contract against an isolated loopback MySQL. */
@EnabledIfSystemProperty(named = "run.mysql", matches = "true")
class AgentRunLifecycleMySqlTests extends AgentRunLifecycleTests {
  @Override
  javax.sql.DataSource database() {
    String base = "jdbc:mysql://127.0.0.1:13336/";
    String schema = "run_lifecycle_" + UUID.randomUUID().toString().replace("-", "");
    new JdbcTemplate(
            new DriverManagerDataSource(
                base + "?useSSL=false&allowPublicKeyRetrieval=true", "root", ""))
        .execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
    return new DriverManagerDataSource(
        base + schema + "?useSSL=false&allowPublicKeyRetrieval=true", "root", "");
  }
}
