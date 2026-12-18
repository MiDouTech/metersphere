package io.metersphere.agent.service;

import io.metersphere.agent.controller.QualityEvidenceWritebackController;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.service.QualityEvidenceWritebackService.Commit;
import io.metersphere.agent.service.QualityEvidenceWritebackService.Receipt;
import io.metersphere.plan.dto.request.TestPlanCaseRunRequest;
import io.metersphere.plan.service.TestPlanFunctionalCaseService;
import io.metersphere.plan.service.TestPlanManagementService;
import io.metersphere.plan.service.TestPlanService;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.domain.AgentToken;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;

class QualityEvidenceWritebackTests {
    private final AgentExecutionReuseAccess access=mock(AgentExecutionReuseAccess.class);
    private final TestPlanFunctionalCaseService cases=mock(TestPlanFunctionalCaseService.class);
    private final TestPlanService plans=mock(TestPlanService.class);
    private final TestPlanManagementService management=mock(TestPlanManagementService.class);
    private QualityEvidenceWritebackService service;
    private JdbcTemplate jdbc;
    private String revision;
    private static final String REF="id\nprivate-row-01\nprivate-row-02";

    @BeforeEach void setup() throws Exception {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc=new JdbcTemplate(ds);
        jdbc.execute(Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_194__quality_evidence_writeback.sql")));
        jdbc.execute("CREATE TABLE test_plan(id varchar PRIMARY KEY,project_id varchar,type varchar,status varchar,actual_end_time bigint,update_time bigint)");
        jdbc.execute("INSERT INTO test_plan VALUES('plan','p','TEST_PLAN','NOT_ARCHIVED',null,1)");
        jdbc.execute("CREATE TABLE test_plan_report(test_plan_id varchar,deleted int,exec_status varchar)");
        jdbc.execute("CREATE TABLE ai_execution_task(test_plan_id varchar,status varchar)");
        jdbc.execute("CREATE TABLE test_plan_collection(id varchar,test_plan_id varchar,type varchar)");
        jdbc.execute("INSERT INTO test_plan_collection VALUES('group','plan','FUNCTIONAL')");
        jdbc.execute("""
                CREATE TABLE functional_case(id varchar PRIMARY KEY,project_id varchar,name varchar,update_time bigint,
                last_execute_time bigint,last_execute_result varchar,version_id varchar,deleted int,latest int)
                """);
        jdbc.execute("INSERT INTO functional_case VALUES('case','p','CSV',1,null,null,'v1',0,1)");
        jdbc.execute("""
                CREATE TABLE test_plan_functional_case(id varchar PRIMARY KEY,test_plan_id varchar,functional_case_id varchar,
                    test_plan_collection_id varchar,last_exec_time bigint,last_exec_result varchar,create_time bigint,pos bigint)
                """);
        jdbc.execute("INSERT INTO test_plan_functional_case VALUES('link','plan','case','group',null,null,1,1)");
        jdbc.execute("""
                CREATE VIEW plan_functional_case_effective AS SELECT id,last_exec_time,last_exec_result,
                    CAST(NULL AS VARCHAR) AS status_source FROM test_plan_functional_case
                """);
        when(access.authorize(eq("p"),anyBoolean(),anyString(),isNull())).thenReturn("actor");
        doAnswer(inv->{
            TestPlanCaseRunRequest request=inv.getArgument(0);
            assertEquals("p",request.getProjectId());
            assertEquals("plan",request.getTestPlanId());
            assertNull(request.getStepsExecResult());
            assertFalse(request.getContent().contains("private-row"));
            jdbc.update("UPDATE functional_case SET last_execute_time=2,last_execute_result=? WHERE id=?",
                    request.getLastExecResult(),request.getCaseId());
            jdbc.update("UPDATE test_plan_functional_case SET last_exec_time=2,last_exec_result=? WHERE id=?",
                    request.getLastExecResult(),request.getId());
            return null;
        }).when(cases).run(any(),any());
        ProxyFactory proxy=new ProxyFactory(new QualityEvidenceWritebackService(jdbc,access,management,cases,plans));
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(ds),new AnnotationTransactionAttributeSource()));
        service=(QualityEvidenceWritebackService)proxy.getProxy();
        revision=service.cases("p","plan",1).getFirst().revision();
    }

    private Commit command(String actual,String expectation,String key) {
        return new Commit(new QualityEvidence.Input("p","COMPARE",REF,actual,"id"),"plan","link","case",revision,key,true,"FORMAL",expectation);
    }

    @Test void replayChecksEntireContentAndNoRowsArePersisted() {
        var request=command(REF,"EQUAL","once");
        var receipt=service.commit(request);
        assertEquals("SUCCESS",receipt.result());
        assertEquals(receipt,service.receipt("p","once"));
        assertEquals(receipt,service.commit(request));
        assertThrows(MSException.class,()->service.commit(command(REF+"\n","EQUAL","once")));
        assertThrows(MSException.class,()->service.commit(command(REF,"EQUAL","another")));
        verify(cases,times(1)).run(any(),any());
        verify(plans,times(1)).setActualStartTime("plan");
        assertFalse(jdbc.queryForMap("SELECT * FROM agent_quality_evidence_writeback").toString().contains("private-row"));
        when(access.authorize(eq("p"),anyBoolean(),anyString(),isNull())).thenReturn("other");
        assertThrows(MSException.class,()->service.receipt("p","once"));
    }

    @Test void duplicateAloneFailsEquality() {
        var receipt=service.commit(command(REF+"\nprivate-row-02","EQUAL","duplicate"));
        assertEquals("ERROR",receipt.result());
        assertEquals(1,receipt.duplicateRows());
        assertEquals(0,receipt.missing()+receipt.extra());
    }

    @Test void inequalityUsesServerDiff() {
        var receipt=service.commit(command("id\nprivate-row-01\nprivate-row-03","DIFFERENT","changed"));
        assertEquals("SUCCESS",receipt.result());
        assertEquals(1,receipt.missing());
        assertEquals(1,receipt.extra());
    }

    @Test void equalFilesDoNotMeetDifferenceExpectation() {
        assertEquals("ERROR",service.commit(command(REF,"DIFFERENT","same")).result());
    }

    @Test void refusesNonFormalOrUnauthorizedAndInvalidRelation() {
        var req=command(REF,"EQUAL","invalid");
        for (var item:List.of(
                new Commit(req.input(),"plan","link","case",revision,"one",true,"PREFLIGHT","EQUAL"),
                new Commit(req.input(),"plan","link","case",revision,"two",false,"FORMAL","EQUAL"),
                new Commit(req.input(),"plan","link","different-case",revision,"three",true,"FORMAL","EQUAL"),
                new Commit(req.input(),"plan","link","case",revision,"four","true","FORMAL","EQUAL"),
                new Commit(new QualityEvidence.Input("p","JTL",REF,REF,"id"),"plan","link","case",revision,"five",true,"FORMAL","EQUAL")))
            assertThrows(MSException.class,()->service.commit(item));
        AgentTokenContext.set(new AgentToken());
        try { assertThrows(MSException.class,()->service.commit(req)); }
        finally { AgentTokenContext.clear(); }
        jdbc.update("UPDATE functional_case SET update_time=9");
        assertThrows(MSException.class,()->service.commit(req));
        jdbc.update("UPDATE functional_case SET update_time=1,project_id='foreign'");
        assertTrue(service.cases("p","plan",1).isEmpty());
        assertThrows(MSException.class,()->service.commit(req));
        verifyNoInteractions(cases,plans);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM agent_quality_evidence_writeback",Integer.class));
    }

    @Test void revokedPermissionAndPlanState() {
        var request=command(REF,"EQUAL","unauthorized");
        jdbc.update("INSERT INTO test_plan_report VALUES('plan',0,'RUNNING')");
        assertThrows(MSException.class,()->service.commit(request));
        jdbc.update("DELETE FROM test_plan_report");
        jdbc.update("UPDATE test_plan SET status='ARCHIVED'");
        assertThrows(MSException.class,()->service.commit(request));
        jdbc.update("UPDATE test_plan SET status='NOT_ARCHIVED'");
        when(access.authorize("p",true,"PROJECT_TEST_PLAN:READ+EXECUTE",null)).thenThrow(AgentBusinessAccess.denied());
        assertThrows(MSException.class,()->service.commit(request));
        assertThrows(MSException.class,()->service.receipt("p","unauthorized"));
        verifyNoInteractions(cases,plans);
    }

    @Test void rollbackIncludesReceiptAndCaseWhenStartTimeFails() {
        doThrow(new IllegalStateException("private-row-01")).when(plans).setActualStartTime("plan");
        var controller=new QualityEvidenceWritebackController(service);
        assertThrows(IllegalStateException.class,()->controller.commit(command(REF,"EQUAL","rollback")));
        assertThrows(MSException.class,()->service.receipt("p","rollback"));
        assertEquals(revision,service.cases("p","plan",1).getFirst().revision());
    }

    @Test void completionDuringRunKeepsWritebackAndRevisionValid() {
        for(String status:List.of("NOT_ARCHIVED","PREPARED","UNDERWAY","COMPLETED")) {
            jdbc.update("UPDATE test_plan SET status=?",status);
            revision=service.cases("p","plan",1).getFirst().revision();
        }
        jdbc.update("UPDATE test_plan SET status='UNDERWAY'");
        revision=service.cases("p","plan",1).getFirst().revision();
        doAnswer(inv->jdbc.update("UPDATE test_plan SET status='COMPLETED',update_time=3"))
                .when(plans).setActualStartTime("plan");
        var request=command(REF,"EQUAL","completed");
        assertEquals("SUCCESS",service.commit(request).result());
        assertEquals(service.commit(request),service.receipt("p","completed"));
        assertNotEquals(revision,service.cases("p","plan",1).getFirst().revision());
        jdbc.update("UPDATE test_plan SET status='UNKNOWN'");
        assertThrows(MSException.class,()->service.cases("p","plan",1));
        verify(cases,times(1)).run(any(),any());
    }
    private void historyRow(String project,String actor,String key,long time) {
        jdbc.update("""
                INSERT INTO agent_quality_evidence_writeback
                (project_id,actor_id,request_id,operation_id,fingerprint,plan_id,relation_id,case_id,source_revision,
                 expectation,execution_result,missing_count,extra_count,duplicate_rows,created_at)
                VALUES (?,?,?,?,'digest','plan','link','case','revision','DIFFERENT','SUCCESS',2,1,3,?)
                """,project,actor,key,UUID.randomUUID().toString(),time);
    }

    @Test void stableHistoryPagesAreScopedBeforePagination() {
        historyRow("p","other","hidden-owner",20);
        historyRow("another","actor","hidden-project",21);
        historyRow("p","actor","first",11);
        for(int i=10;i<=30;i++) historyRow("p","actor","req-"+i,10);
        historyRow("p","actor","zzz",9);
        var first=service.receipts("p",1);
        assertEquals(20,first.size());
        assertEquals("first",first.getFirst().requestId());
        assertEquals("req-30",first.get(1).requestId());
        assertEquals("req-12",first.getLast().requestId());
        assertEquals(List.of("req-11","req-10","zzz"),service.receipts("p",2).stream().map(Receipt::requestId).toList());
        assertEquals(service.receipt("p","req-12"),first.getLast());
        assertTrue(service.receipts("p",3).isEmpty());
        when(access.authorize(eq("p"),anyBoolean(),anyString(),isNull())).thenReturn("other");
        assertEquals(List.of("hidden-owner"),service.receipts("p",1).stream().map(Receipt::requestId).toList());
    }

    @Test void receiptHistoryRejectsTokenRevocationAndBadPages() {
        historyRow("p","actor","visible",10);
        assertThrows(BusinessGovernanceException.class,()->service.receipts("p",0));
        assertThrows(BusinessGovernanceException.class,()->service.receipts("p",Integer.MAX_VALUE));
        AgentTokenContext.set(new AgentToken());
        try { assertThrows(MSException.class,()->service.receipts("p",1)); }
        finally { AgentTokenContext.clear(); }
        when(access.authorize("p",false,"FUNCTIONAL_CASE:READ",null)).thenThrow(AgentBusinessAccess.denied());
        assertThrows(MSException.class,()->service.receipts("p",1));
    }

    @Test void historyHttpUsesWebSessionAndRejectsIdentityOverrides() throws Exception {
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(new QualityEvidenceWritebackController(service))
                .setControllerAdvice(new io.metersphere.system.controller.handler.ResultResponseBodyAdvice()).build();
        historyRow("p","actor","visible",10);
        historyRow("p","other","hidden",11);
        for(String url:List.of("/ai/quality/evidence/receipts","/api/ai/quality/evidence/receipts")) {
            mvc.perform(get(url).header("PROJECT","p").param("projectId","p").param("_t","123"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                    .andExpect(jsonPath("$.data[0].requestId").value("visible"))
                    .andExpect(jsonPath("$.data[0].actorId").doesNotExist())
                    .andExpect(jsonPath("$.data[0].fingerprint").doesNotExist())
                    .andExpect(jsonPath("$.data[0].duplicateRows").value(3));
            mvc.perform(get(url).param("projectId","p").param("page","2"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
            for(String field:List.of("actorId","userId","actor_id","owner")) {
                mvc.perform(get(url).param("projectId","p").param(field,"other"))
                        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.traceId").exists());
            }
            mvc.perform(get(url).param("projectId","p","another")).andExpect(status().isBadRequest());
            mvc.perform(get(url).param("projectId","p").param("page","-1")).andExpect(status().isBadRequest());
            mvc.perform(get(url).header("PROJECT","another").param("projectId","p")).andExpect(status().isForbidden());
        }
        when(access.authorize("p",true,"PROJECT_TEST_PLAN:READ+EXECUTE",null)).thenThrow(AgentBusinessAccess.denied());
        mvc.perform(get("/ai/quality/evidence/receipts").param("projectId","p"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.traceId").exists());
    }
    @Test void bothRoutesBindInputAndExposeOnlySafeSummary() throws Exception {
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(new QualityEvidenceWritebackController(service))
                .setControllerAdvice(new io.metersphere.system.controller.handler.ResultResponseBodyAdvice()).build();
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        for(String url:List.of("/ai/quality/evidence","/api/ai/quality/evidence")) {
            mvc.perform(get(url+"/cases").param("projectId","p").param("planId","plan"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value("link"))
                    .andExpect(jsonPath("$.data[0].caseId").value("case"))
                    .andExpect(jsonPath("$.data[0].revision").isString());
            var payload=mapper.writeValueAsBytes(command(REF+"\nprivate-row-01","EQUAL","http"));
            var response=mvc.perform(post(url+"/commit").contentType("application/json").content(payload))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.result").value("ERROR"))
                    .andExpect(jsonPath("$.data.duplicateRows").value(1)).andReturn();
            assertFalse(response.getResponse().getContentAsString().contains("private-row"));
            mvc.perform(get(url+"/receipt").param("projectId","p").param("requestId","http"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.expectation").value("EQUAL"))
                    .andExpect(jsonPath("$.data.requestId").value("http"))
                    .andExpect(jsonPath("$.data.createdAt").isNumber());
            var invalid=mapper.writeValueAsBytes(command("wrong\nprivate-row-01","EQUAL","invalid-http"));
            var error=mvc.perform(post(url+"/commit").contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.traceId").exists()).andReturn();
            assertFalse(error.getResponse().getContentAsString().contains("private-row"));
        }
        verify(cases,times(1)).run(any(),any());
    }

    @Test void concurrentDifferentRequestIdsCannotOverwriteTheSameRevision() throws Exception {
        try(var workers=Executors.newFixedThreadPool(2)) {
            Callable<Boolean> attempt=()->{
                try {
                    service.commit(command(REF,"EQUAL",UUID.randomUUID().toString()));
                    return true;
                } catch (BusinessGovernanceException failure) {
                    assertEquals("QUALITY_WRITEBACK_CONFLICT",failure.code());
                    return false;
                }
            };
            var results=workers.invokeAll(List.of(attempt,attempt));
            assertNotEquals(results.getFirst().get(),results.getLast().get());
        }
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM agent_quality_evidence_writeback",Integer.class));
        verify(cases,times(1)).run(any(),any());
    }
    @Test void concurrentRetryExecutesOnlyOnce() throws Exception {
        var request=command(REF,"EQUAL","race");
        try (var workers=Executors.newFixedThreadPool(2)) {
            Callable<Receipt> submit=()->service.commit(request);
            var receipts=workers.invokeAll(List.of(submit,submit));
            assertEquals(receipts.getFirst().get(),receipts.getLast().get());
        }
        verify(cases,times(1)).run(any(),any());
        verify(plans,times(1)).setActualStartTime("plan");
    }
}
