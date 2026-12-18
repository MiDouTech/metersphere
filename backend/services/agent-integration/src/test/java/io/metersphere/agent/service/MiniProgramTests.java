package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentExecutionArtifactDTO;
import io.metersphere.agent.dto.AgentHumanRequestDTO;
import io.metersphere.agent.service.MiniProgramService.*;
import io.metersphere.sdk.exception.MSException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MiniProgramTests {
    private final AgentExecutionReuseAccess access=mock(AgentExecutionReuseAccess.class);
    private final AgentExecutionArtifactService artifacts=mock(AgentExecutionArtifactService.class);
    private final AgentHumanRequestService humans=spy(new AgentHumanRequestService());
    private JdbcTemplate jdbc;
    private MiniProgramService service;
    private AgentExecutionArtifactDTO proof;

    @BeforeEach void setup() throws Exception {
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        jdbc.execute(Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_190__mini_assistance.sql")));
        jdbc.execute("CREATE TABLE ai_execution_attempt(id varchar,task_id varchar,attempt_no int,status varchar,start_time bigint)");
        jdbc.execute("CREATE TABLE ai_execution_task(id varchar,project_id varchar,name varchar,status varchar)");
        jdbc.execute("INSERT INTO ai_execution_task VALUES('t','p','Test','WAITING_HUMAN')");
        jdbc.execute("INSERT INTO ai_execution_attempt VALUES('e','t',2,'RUNNING',10)");
        jdbc.execute("""
            CREATE TABLE ai_execution_human_request(id varchar,task_id varchar,project_id varchar,request_type varchar,
            status varchar,expires_at bigint,assigned_to varchar,responded_by varchar,responded_at bigint,
            updated_at bigint,resolution_version int,resolved_reason varchar)
            """);
        ReflectionTestUtils.setField(humans,"jdbcTemplate",jdbc);
        doAnswer(inv->{
            jdbc.update("INSERT INTO ai_execution_human_request VALUES('h','t','p','MINI_ASSIST','PENDING',?,'u',null,null,null,0,null)",(Long)inv.getArgument(8));
            var request=new AgentHumanRequestDTO();
            request.setId("h");
            return request;
        }).when(humans).create(eq("t"),eq("p"),eq("MINI_ASSIST"),anyString(),anyString(),anyString(),eq("u"),eq("u"),anyLong());
        when(access.authorize(anyString(),anyBoolean(),anyString(),isNull())).thenReturn("u");
        proof=new AgentExecutionArtifactDTO();
        proof.setId("file");
        proof.setExecutionId("e");
        proof.setTaskId("t");
        proof.setStatus("AVAILABLE");
        proof.setRedacted(true);
        proof.setContentType("image/png");
        proof.setSha256(DigestUtils.sha256Hex(new byte[]{1}));
        when(artifacts.list("t")).thenReturn(List.of(proof));
        when(artifacts.download("t","file")).thenReturn(ResponseEntity.ok(new byte[]{1}));
        service=new MiniProgramService(jdbc,access,artifacts,humans);
    }

    private Change change(int revision,Operation op,Source source) {
        return new Change("p","e",revision,UUID.randomUUID().toString(),op,source,
                op==Operation.ATTACH?"file":null,true);
    }

    private String status(Source source) {
        return service.review("p","e").items().stream().filter(i->i.source()==source).findFirst().orElseThrow().status();
    }

    @Test void simulatorCannotCoverRealDevice() {
        assertEquals("e",service.runs("p",1).getFirst().executionId());
        var attach=change(0,Operation.ATTACH,Source.DEVTOOLS);
        assertEquals(1,service.change(attach));
        assertEquals(1,service.change(attach));
        assertEquals("SIMULATED",status(Source.DEVTOOLS));
        assertEquals("MISSING",status(Source.CAMERA));
        assertEquals("MISSING",status(Source.LOCATION));
        assertThrows(MSException.class,()->service.change(change(1,Operation.ATTACH,Source.CAMERA)));
        service.change(change(1,Operation.OPEN,Source.CAMERA));
        assertThrows(MSException.class,()->service.change(change(2,Operation.ATTACH,Source.CAMERA)));
        assertEquals("PENDING",status(Source.CAMERA));
        service.change(change(2,Operation.CANCEL,Source.CAMERA));
        assertEquals("CANCELLED",status(Source.CAMERA));
    }

    @Test void isolationAndIntegrity() {
        assertThrows(MSException.class,()->service.review("wrong","e"));
        proof.setExecutionId("previous");
        assertTrue(service.review("p","e").proofs().isEmpty());
        proof.setExecutionId("e");
        proof.setRedacted(false);
        assertTrue(service.review("p","e").proofs().isEmpty());
        proof.setRedacted(true);
        proof.setSha256("0".repeat(64));
        assertThrows(MSException.class,()->service.change(change(0,Operation.ATTACH,Source.DEVTOOLS)));
        when(access.authorize("p",false,"AI_EVIDENCE:READ",null)).thenThrow(AgentBusinessAccess.denied());
        assertThrows(MSException.class,()->service.review("p","e"));
    }

    @Test void humanAssistanceOnlyCoversDeclaredSource() {
        service.change(change(0,Operation.OPEN,Source.LOCATION));
        assertEquals("PENDING",status(Source.LOCATION));
        service.change(change(1,Operation.ATTACH,Source.LOCATION));
        assertEquals("ATTESTED",status(Source.LOCATION));
        assertEquals("MISSING",status(Source.CAMERA));
        proof.setRetentionUntil(1L);
        assertEquals("UNAVAILABLE",status(Source.LOCATION));
        assertEquals("WAITING_HUMAN",jdbc.queryForObject("SELECT status FROM ai_execution_task",String.class));
    }

    @Test void expiryDoesNotStopUnrelatedExecution() {
        service.change(change(0,Operation.OPEN,Source.CAMERA));
        jdbc.update("UPDATE ai_execution_human_request SET expires_at=0");
        assertEquals(1,humans.expirePendingRequests(System.currentTimeMillis()));
        assertEquals("EXPIRED",status(Source.CAMERA));
        assertEquals("WAITING_HUMAN",jdbc.queryForObject("SELECT status FROM ai_execution_task",String.class));
    }
}
