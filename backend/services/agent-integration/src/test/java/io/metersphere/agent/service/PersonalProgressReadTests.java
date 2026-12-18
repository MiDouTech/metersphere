package io.metersphere.agent.service;

import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PersonalProgressReadTests {
    private final AgentExecutionPackageService packages = mock(AgentExecutionPackageService.class);
    private final AgentTaskClaimService tasks = mock(AgentTaskClaimService.class);
    private final Map<String,Object> args = Map.of("projectId","p","sourceType","TASK","sourceId","t","owner","other");
    private JdbcTemplate jdbc;
    private AgentExecutionProgressService service;

    @BeforeEach
    void setup() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE ai_execution_task(id varchar,project_id varchar,create_user varchar,task_origin varchar,executor_channel varchar)");
        jdbc.execute("INSERT INTO ai_execution_task VALUES('t','p','me','PERSONAL_MCP','EXTERNAL_MCP_AGENT')");
        jdbc.execute("CREATE TABLE ai_execution_reuse_progress(id varchar,project_id varchar,source_type varchar,source_id varchar,revision int,state_json varchar,update_time bigint)");
        jdbc.execute("CREATE TABLE ai_execution_progress_event(progress_id varchar,revision int,state_hash varchar,create_time bigint)");
        when(packages.authorize("p",false,"AI_EXECUTION:READ")).thenReturn("me");
        service = new AgentExecutionProgressService(jdbc, packages, mock(ExternalExecutorService.class), tasks);
    }

    @AfterEach
    void clean() {
        AgentTokenContext.clear();
        jdbc.execute("SHUTDOWN");
    }

    @Test
    void authenticatedOwnerCanReadOnlyTheirOwnTask() {
        assertEquals(0,service.get(args).get("revision"));
        assertTrue(service.events(args).isEmpty());
        jdbc.execute("INSERT INTO ai_execution_reuse_progress VALUES('value','p','TASK','t',2,'{}',100)");
        assertEquals(2,service.get(args).get("revision"));
        verifyNoInteractions(tasks);
    }

    @Test
    void wrongOwnerProjectOrChannelCannotReadStateOrEvents() {
        for (String field : new String[]{"create_user","project_id","task_origin","executor_channel"}) {
            jdbc.execute("UPDATE ai_execution_task SET create_user='me',project_id='p',task_origin='PERSONAL_MCP',executor_channel='EXTERNAL_MCP_AGENT'");
            jdbc.execute("UPDATE ai_execution_task SET "+field+"='other'");
            assertThrows(RuntimeException.class,()->service.get(args));
            assertThrows(RuntimeException.class,()->service.events(args));
        }
    }

    @Test
    void projectDenialAndTokenChecksAreRetained() {
        AgentTokenContext.set(new AgentToken());
        when(tasks.getPersonalTask("t")).thenThrow(new IllegalStateException("token denied"));
        assertThrows(IllegalStateException.class,()->service.get(args));
        verify(tasks).getPersonalTask("t");
        AgentTokenContext.clear();
        when(packages.authorize("p",false,"AI_EXECUTION:READ")).thenThrow(new IllegalStateException("permission revoked"));
        assertThrows(IllegalStateException.class,()->service.get(args));
        when(packages.authorize("p",true,"AI_EXECUTION:RUN")).thenReturn("me");
        assertThrows(IllegalStateException.class,()->service.save(args));
        verify(tasks,times(2)).getPersonalTask("t");
    }
}
