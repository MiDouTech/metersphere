package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentRunnerLeaseAssignmentDTO;
import io.metersphere.agent.dto.AgentTaskClaimRequest;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.utils.SessionUtils;
import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PersonalHandoffTests {
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private PersonalHandoffService service;
    private final AgentBusinessAccess access = mock(AgentBusinessAccess.class);
    private final AgentTaskExecutionApplicationService tasks = mock(AgentTaskExecutionApplicationService.class);
    private MockedStatic<SessionUtils> session;

    @BeforeEach void setup() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        jdbc.execute(Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_188__personal_handoff.sql")));
        jdbc.execute("CREATE TABLE project(id varchar,deleted int,enable int)");
        jdbc.execute("INSERT INTO project VALUES('p',0,1)");
        jdbc.execute("""
                CREATE TABLE ai_execution_task(id varchar,name varchar,project_id varchar,create_user varchar,
                task_origin varchar,executor_channel varchar,status varchar,version int,attempt_count int,
                max_attempts int,timeout_at bigint,update_time bigint,required_capabilities varchar)
                """);
        jdbc.execute("""
                INSERT INTO ai_execution_task VALUES
                ('t','first','p','u','PERSONAL_MCP','EXTERNAL_MCP_AGENT','QUEUED',2,0,1,null,1,'[]'),
                ('other','other','p','v','PERSONAL_MCP','EXTERNAL_MCP_AGENT','QUEUED',2,0,1,null,1,'[]'),
                ('web','web','p','u','PLATFORM_MANUAL','EXTERNAL_MCP_AGENT','QUEUED',2,0,1,null,1,'[]')
                """);
        session = mockStatic(SessionUtils.class);
        session.when(SessionUtils::getUserId).thenReturn("u");
        when(access.userHasPermission(eq("u"),eq("p"),anyString())).thenReturn(true);
        when(access.project("p","AI_EXECUTION:RUN",true)).thenReturn("u");
        service = new PersonalHandoffService(jdbc,access,tasks,mock(AgentExecLogService.class));
    }

    @AfterEach void clear() { if (session!=null) session.close(); }

    private PersonalHandoffService.Issue issue(String previous) {
        return new PersonalHandoffService.Issue("p","t",2,UUID.randomUUID().toString(),previous);
    }

    @Test void directSearchAndClaimRecheckOwnerAndRole() {
        var context=new io.metersphere.system.domain.AgentToken();
        context.setId("token-id");
        context.setUserId("u");
        io.metersphere.agent.security.AgentTokenContext.set(context);
        try {
            var claims=new AgentTaskClaimService();
            var mapper=mock(io.metersphere.agent.mapper.AgentExecutionMapper.class);
            var projects=mock(AgentProjectService.class);
            when(projects.resolveProjectId("p")).thenReturn("p");
            org.springframework.test.util.ReflectionTestUtils.setField(claims,"executionMapper",mapper);
            org.springframework.test.util.ReflectionTestUtils.setField(claims,"agentProjectService",projects);
            org.springframework.test.util.ReflectionTestUtils.setField(claims,"businessAccess",access);
            org.springframework.test.util.ReflectionTestUtils.setField(claims,"channelPolicy",new AgentExecutionChannelPolicy());
            var task=new io.metersphere.agent.dto.AgentExecutionTaskDTO();
            task.setId("later");
            task.setTaskOrigin("PERSONAL_MCP");
            task.setExecutorChannel("EXTERNAL_MCP_AGENT");
            task.setCreateUser("v");
            when(mapper.selectQueuedTasksForAgent(eq("p"),eq("u"),eq("later"),isNull(),anyInt())).thenReturn(List.of(task));
            var request=new AgentTaskClaimRequest();
            request.setProjectId("p");
            request.setTaskId("later");
            assertTrue(claims.search(request).getItems().isEmpty());
            assertThrows(MSException.class,()->claims.claim(request));
            task.setCreateUser("u");
            task.setRequiredCapabilities("[\"evidence.upload\"]");
            assertEquals(1,claims.search(request).getItems().size());
            assertNull(claims.claim(request));
            when(access.project("p","AI_EXECUTION:RUN",true)).thenThrow(AgentBusinessAccess.denied());
            assertThrows(MSException.class,()->claims.claim(request));
            verify(access,times(2)).project("p","AI_EXECUTION:READ",false);
        } finally {
            io.metersphere.agent.security.AgentTokenContext.clear();
        }
    }
    @Test void queueFiltersBeforeLimit() throws Exception {
        String resource="io/metersphere/agent/mapper/AgentExecutionMapper.xml";
        var config=new org.apache.ibatis.session.Configuration();
        try(var stream=getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(stream);
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(stream,config,resource,config.getSqlFragments()).parse();
        }
        var mapped=config.getMappedStatement("io.metersphere.agent.mapper.AgentExecutionMapper.selectQueuedTasksForAgent");
        var params=new java.util.HashMap<String,Object>();
        params.put("projectId","p");
        params.put("owner","u");
        params.put("taskId","later");
        params.put("limit",20);
        var bound=mapped.getBoundSql(params);
        String query=bound.getSql();
        assertTrue(query.indexOf("AND id = ?")>0 && query.indexOf("AND id = ?")<query.indexOf("LIMIT"));
        assertTrue(query.contains("create_user = ?"));
        assertEquals(List.of("projectId","owner","taskId","limit"),bound.getParameterMappings().stream()
                .map(org.apache.ibatis.mapping.ParameterMapping::getProperty).toList());
        params.remove("taskId");
        assertFalse(mapped.getBoundSql(params).getSql().contains("AND id = ?"));
    }
    @Test void scopesAndRotation() {
        assertEquals(1,service.list("p").size());
        var first=issue(null);
        String ref=service.issue(first);
        assertEquals(ref,service.issue(first));
        assertThrows(MSException.class,()->service.issue(issue(null)));
        assertThrows(MSException.class,()->service.issue(new PersonalHandoffService.Issue("p","other",2,first.requestId(),null)));
        assertThrows(MSException.class,()->service.issue(new PersonalHandoffService.Issue("p","web",2,first.requestId(),null)));
        assertEquals("PENDING",service.list("p").getFirst().state());
        String next=service.issue(issue(ref));
        assertThrows(MSException.class,()->service.claim(ref,List.of()));
        when(access.project("p","AI_EXECUTION:RUN",true)).thenReturn("v");
        assertThrows(MSException.class,()->service.claim(next,List.of()));
        when(access.project("p","AI_EXECUTION:RUN",true)).thenReturn("u");
        service.cancel(new PersonalHandoffService.Cancel("p",next));
        assertThrows(MSException.class,()->service.claim(next,List.of()));
        String last=service.issue(issue(next));
        jdbc.update("UPDATE ai_personal_handoff SET expires_at=0");
        assertEquals("EXPIRED",service.list("p").getFirst().state());
        assertThrows(MSException.class,()->service.claim(last,List.of()));
        verifyNoInteractions(tasks);
    }

    @Test void rollbackAndConcurrentRedemption() throws Exception {
        String ref=service.issue(issue(null));
        assertThrows(MSException.class,()->tx.execute(s->service.claim(ref,List.of())));
        assertEquals("PENDING",service.list("p").getFirst().state());
        when(tasks.claim(any(AgentTaskClaimRequest.class))).thenReturn(new AgentRunnerLeaseAssignmentDTO());
        Callable<Boolean> attempt=()->{
            try {
                return tx.execute(s->service.claim(ref,List.of())!=null);
            } catch (MSException denied) {
                return false;
            }
        };
        try(var pool=Executors.newFixedThreadPool(2)) {
            var results=pool.invokeAll(List.of(attempt,attempt));
            assertNotEquals(results.getFirst().get(),results.getLast().get());
        }
        assertEquals("CLAIMED",service.list("p").getFirst().state());
        assertThrows(MSException.class,()->service.claim(ref,List.of()));
        verify(tasks,times(2)).claim(any(AgentTaskClaimRequest.class));
    }
}
