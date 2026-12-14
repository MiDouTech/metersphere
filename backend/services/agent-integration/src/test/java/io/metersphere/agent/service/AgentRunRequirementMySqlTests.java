package io.metersphere.agent.service;

import java.util.UUID;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Same requirement scenarios, with the actual MySQL dialect, unique keys and InnoDB locks. */
@EnabledIfSystemProperty(named = "run.mysql", matches = "true")
class AgentRunRequirementMySqlTests extends AgentRunRequirementAcceptanceTests {
  @Override
  ExternalExecutorServiceTests newFixture() {
    return new ExternalExecutorServiceTests() {
      @Override
      javax.sql.DataSource database() {
        String config = System.getProperty("run.mysql.config");
        if(config==null)throw new IllegalStateException("An explicitly isolated run test instance is required");
        var properties=new java.util.Properties();
        try(var reader=java.nio.file.Files.newBufferedReader(java.nio.file.Path.of(config))){properties.load(reader);}
        catch(java.io.IOException invalid){throw new IllegalStateException("Cannot read isolated run test configuration",invalid);}
        String server=properties.getProperty("url","");
        int options=server.indexOf('?');
        if(!server.startsWith("jdbc:mysql://127.0.0.1:")||options<0||!server.substring(0,options).endsWith("/")||!"true".equals(properties.getProperty("isolated")))
          throw new IllegalStateException("Only explicitly isolated loopback test instances are permitted");
        String user=properties.getProperty("user"),password=properties.getProperty("password");
        var admin=new JdbcTemplate(new DriverManagerDataSource(server,user,password));
        if(!java.util.Objects.equals(properties.getProperty("serverUuid"),admin.queryForObject("SELECT @@server_uuid",String.class)))
          throw new IllegalStateException("Run test instance identity mismatch");
        String schema = "run_acceptance_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
        return new DriverManagerDataSource(
            server.substring(0,options)+schema+server.substring(options),user,password);
      }
    };
  }
}
