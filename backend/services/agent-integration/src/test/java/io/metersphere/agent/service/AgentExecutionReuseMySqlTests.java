package io.metersphere.agent.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Uses only an isolated, generated schema on the explicit loopback verification instance. */
@EnabledIfSystemProperty(named="quality.mysql",matches="true")
class AgentExecutionReuseMySqlTests {
    @Test void migrationTransactionsAndIdempotencyUseRealMySql() throws Exception {
        String prefix="jdbc:mysql://127.0.0.1:13326/";
        String options="?useSSL=false&allowPublicKeyRetrieval=true";
        var admin=new JdbcTemplate(new DriverManagerDataSource(prefix+"quality_verify"+options,"root","quality-test-only"));
        String schema="reuse_verify_"+UUID.randomUUID().toString().replace("-","");
        admin.execute("CREATE DATABASE `"+schema+"` CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
        try {
            var dataSource=new DriverManagerDataSource(prefix+schema+options,"root","quality-test-only");
            var jdbc=new JdbcTemplate(dataSource);
            jdbc.execute("CREATE TABLE project(id VARCHAR(64) PRIMARY KEY)");jdbc.update("INSERT INTO project VALUES ('p')");
            for(String sql:Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_174__execution_reuse_packages.sql")).split(";"))if(!sql.isBlank())jdbc.execute(sql);
            var auth=mock(AgentExecutionReuseAccess.class);when(auth.authorize(anyString(),anyBoolean(),anyString(),anyString())).thenReturn("user");
            var service=new AgentExecutionPackageService(jdbc,auth);
            var transaction=new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            var request=AgentExecutionPackageServiceTests.candidate();
            var first=transaction.execute(status->service.saveCandidate(request));
            assertEquals(first,transaction.execute(status->service.saveCandidate(request)));
            var rollback=new LinkedHashMap<>(request);rollback.put("requestId","rollback-verification");
            assertThrows(IllegalStateException.class,()->transaction.execute(status->{service.saveCandidate(rollback);throw new IllegalStateException("test rollback");}));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ai_execution_package_version",Integer.class));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ai_execution_reuse_receipt",Integer.class));
        } finally {admin.execute("DROP DATABASE `"+schema+"`");}
    }
}
