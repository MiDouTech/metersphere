package io.metersphere.agent.service;

import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentExecutionProgressServiceTests {
    @Test void snapshotPersistsUnknownActionsAndCasPreventsOverwrite() throws Exception {
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE project(id VARCHAR(64) PRIMARY KEY)");jdbc.update("INSERT INTO project VALUES ('p')");
        jdbc.execute("CREATE TABLE agent_run_lifecycle(session_id VARCHAR(64) PRIMARY KEY,phase VARCHAR(24))");
        for(String sql:Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_174__execution_reuse_packages.sql")).split(";"))if(!sql.isBlank())jdbc.execute(sql);
        var auth=mock(AgentExecutionReuseAccess.class);when(auth.authorize(anyString(),anyBoolean(),anyString(),anyString())).thenReturn("user");
        var packages=new AgentExecutionPackageService(jdbc,auth);
        var external=mock(ExternalExecutorService.class);
        var tasks=mock(AgentTaskClaimService.class);
        var service=new AgentExecutionProgressService(jdbc,packages,external,tasks);
        service.claim(Map.of("projectId","p","sourceType","EXTERNAL_SESSION","sourceId","s","ownerKey","owner-123456789012345678901234567890"));
        var request=new LinkedHashMap<String,Object>(Map.of("projectId","p","sourceType","EXTERNAL_SESSION","sourceId","s","expectedRevision",0,"requestId","progress-1","state",Map.of("nextAction","query-order","actions",List.of(Map.of("operationKey","order-1","status","UNKNOWN","sideEffect",true)))));
        request.put("ownerKey","owner-123456789012345678901234567890");
        var first=service.save(request);
        assertEquals(first,service.save(request));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ai_execution_progress_event",Integer.class));
        assertEquals(List.of("order-1"),service.get(Map.of("projectId","p","sourceType","EXTERNAL_SESSION","sourceId","s")).get("requiresReconciliation"));
        request.put("requestId","progress-2");
        assertThrows(RuntimeException.class,()->service.save(request));
        assertThrows(RuntimeException.class,()->service.claim(Map.of("projectId","p","sourceType","EXTERNAL_SESSION","sourceId","s","ownerKey","other-123456789012345678901234567890")));
        verify(external,atLeastOnce()).requireSession("p","s",true);
        verifyNoInteractions(tasks);
    }
}
