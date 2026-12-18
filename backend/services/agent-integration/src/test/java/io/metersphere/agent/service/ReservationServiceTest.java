package io.metersphere.agent.service;

import io.metersphere.agent.service.ReservationService.*;
import java.nio.file.*;
import io.metersphere.agent.controller.ReservationController;
import io.metersphere.system.controller.handler.ResultResponseBodyAdvice;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReservationServiceTest {
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private GlobalAssetAccess global;
    private AgentExecutionReuseAccess projects;
    private ReservationService service;
    private final String key="a".repeat(64)+":1";

    private final String secondKey="b".repeat(64)+":2";

    @BeforeEach void setup() throws Exception {
        var db=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        jdbc=new JdbcTemplate(db);
        tx=new TransactionTemplate(new DataSourceTransactionManager(db));
        jdbc.execute(Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_191__business_instance_reservation.sql")));
        jdbc.execute(Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_195__reservation_plan_requirement.sql")));
        jdbc.execute("CREATE TABLE data_asset_record_usage(asset_id VARCHAR, record_key VARCHAR,used_time BIGINT,actor_id VARCHAR,PRIMARY KEY(asset_id,record_key))");
        jdbc.execute("CREATE TABLE ai_environment_execution_profile(organization_id VARCHAR,project_id VARCHAR,environment_id VARCHAR,enabled INT,environment_type VARCHAR,production_allowed INT)");
        jdbc.update("INSERT INTO ai_environment_execution_profile VALUES('org','p','test',1,'TEST',0)");
        global=mock(GlobalAssetAccess.class);
        projects=mock(AgentExecutionReuseAccess.class);
        actor("a");
        var assets=mock(DataAssetService.class);
        var records=mock(DataAssetRecordService.class);
        for(String asset:List.of("one","two","three")) {
            String version="v"+asset;
            when(assets.resolveForProject("p",asset,version)).thenReturn(Map.of("currentVersionId",version,
                "reuse",Map.of("environmentRef","test")));
            var values=Map.of("environmentId","test","systemId","orders","merchantId",asset.equals("three")?"10006233":"10006138","objectType","order");
            var record=Map.of("values",values,"sourceObjectId","order-1","cleanupStatus","RETAINED");
            var row=Map.of("recordKey",key,"used",false,"content",record);
            var second=Map.of("recordKey",secondKey,"used",false,"content",
                    Map.of("values",values,"sourceObjectId","order-2","cleanupStatus","RETAINED"));
            when(records.page("p",asset,version,1,100)).thenReturn(Map.of("items",List.of(row,second)));
        }
        service=new ReservationService(jdbc,global,projects,assets,records);
    }

    private void actor(String user) {
        when(global.authorize(eq("p"),anyString())).thenReturn(new GlobalAssetAccess.Scope("org",user));
        when(projects.authorize(eq("p"),anyBoolean(),anyString(),isNull())).thenReturn(user);
    }

    private Command reserve(String request,String asset) {
        return new Command("p",request,"RESERVE",null,0,asset,"v"+asset,1,key,10,true);
    }

    private Command change(Item item,String op) {
        return new Command("p",UUID.randomUUID().toString(),op,item.id(),item.revision(),null,null,0,null,0,true);
    }

    private Item apply(Command command) {
        return tx.execute(status -> service.apply(command));
    }

    private void planData() throws Exception {
        jdbc.execute(Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_192__case_import_data_requirement.sql")));
        jdbc.execute("CREATE TABLE project(id VARCHAR PRIMARY KEY,organization_id VARCHAR,deleted INT,enable INT)");
        jdbc.execute("INSERT INTO project VALUES('p','org',0,1),('other','org',0,1)");
        jdbc.execute("CREATE TABLE test_plan(id VARCHAR PRIMARY KEY,project_id VARCHAR,type VARCHAR,status VARCHAR)");
        jdbc.execute("""
                INSERT INTO test_plan VALUES('plan','p','TEST_PLAN','NOT_ARCHIVED'),
                    ('next','p','TEST_PLAN','UNDERWAY'),('foreign','other','TEST_PLAN','NOT_ARCHIVED'),
                    ('unrelated','p','TEST_PLAN','NOT_ARCHIVED')
                """);
        jdbc.execute("CREATE TABLE functional_case(id VARCHAR PRIMARY KEY,project_id VARCHAR,deleted INT,latest INT,update_time BIGINT)");
        jdbc.execute("INSERT INTO functional_case VALUES('c','p',0,1,20)");
        jdbc.execute("CREATE TABLE test_plan_functional_case(test_plan_id VARCHAR,functional_case_id VARCHAR)");
        jdbc.execute("INSERT INTO test_plan_functional_case VALUES('plan','c'),('plan','c'),('next','c'),('foreign','c')");
        jdbc.execute("""
                INSERT INTO functional_case_data_requirement
                (organization_id,project_id,case_id,case_revision,asset_id,version_id,quantity,job_id,sheet_no,row_no,actor_id,created_at)
                VALUES ('org','p','c',20,'one','vone',1,'job',4,1,'a',1)
                """);
    }

    private Command plan(String request,String plan,String record) {
        return new Command("p",request,"RESERVE",null,0,"one","vone",1,record,10,true,plan,"c",20L);
    }

    @Test void legacyCommandFingerprintsAndManualHistoryStayReadable() {
        var command=reserve("old","one");
        Item held=apply(command);
        String legacy="{\"projectId\":\"p\",\"requestId\":\"old\",\"operation\":\"RESERVE\",\"reservationId\":null,"
                +"\"revision\":0,\"assetId\":\"one\",\"versionId\":\"vone\",\"page\":1,\"recordKey\":\""+key+"\",\"minutes\":10,\"confirmed\":true}";
        assertEquals(org.apache.commons.codec.digest.DigestUtils.sha256Hex(legacy),
                jdbc.queryForObject("SELECT fingerprint FROM agent_business_reservation_event",String.class));
        assertNull(service.list("p",1).getFirst().planId());
        assertEquals(held,apply(command));
        assertThrows(BusinessGovernanceException.class,()->apply(plan("old","plan",key)));
    }

    @Test void planCommandRequiresCompleteCurrentAuthorizedDemand() throws Exception {
        planData();
        assertThrows(BusinessGovernanceException.class,()->apply(new Command("p","partial","RESERVE",null,0,
                "one","vone",1,key,10,true,"plan","c",null)));
        for(String value:List.of("foreign","unrelated"))
            assertThrows(BusinessGovernanceException.class,()->apply(plan(value,value,key)));
        var command=plan("request","plan",key);
        for(String mutation:List.of("UPDATE test_plan SET status='ARCHIVED'","UPDATE functional_case SET latest=0",
                "UPDATE functional_case SET update_time=21","UPDATE functional_case SET project_id='other'",
                "UPDATE project SET organization_id='other'","UPDATE functional_case_data_requirement SET version_id='stale'",
                "DELETE FROM functional_case_data_requirement")) {
            tx.executeWithoutResult(status->{
                jdbc.update(mutation);
                assertThrows(BusinessGovernanceException.class,()->service.apply(command));
                status.setRollbackOnly();
            });
        }
        when(projects.authorize("p",false,"FUNCTIONAL_CASE:READ",null)).thenThrow(AgentBusinessAccess.denied());
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->apply(command));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM agent_business_reservation_event",Integer.class));
    }

    @Test void allActorsShareQuantityButIndependentPlansDoNot() throws Exception {
        planData();
        var command=plan("first","plan",key);
        var held=apply(command);
        assertEquals(held,apply(command));
        actor("b");
        assertEquals("RESERVATION_QUANTITY_CONFLICT",assertThrows(BusinessGovernanceException.class,
                ()->apply(plan("next","plan",secondKey))).code());
        assertEquals("next",apply(plan("next","next",secondKey)).planId());
        actor("a");
        assertEquals("CONSUMED",apply(change(held,"CONSUME")).state());
        apply(change(apply(reserve("manual","three")),"RELEASE"));
        assertEquals("RESERVATION_QUANTITY_CONFLICT",assertThrows(BusinessGovernanceException.class,
                ()->apply(plan("second","plan",secondKey))).code());
    }

    @Test void quarantineAndConsumptionCountUntilVerifiedUnused() throws Exception {
        planData();
        var first=apply(plan("first","plan",key));
        assertEquals("RELEASED",apply(change(first,"RELEASE")).state());
        var held=apply(plan("again","plan",key));
        var unknown=apply(change(held,"UNKNOWN"));
        assertThrows(BusinessGovernanceException.class,()->apply(plan("second","plan",secondKey)));
        assertEquals("RELEASED",apply(change(unknown,"VERIFY_UNUSED")).state());
        var second=apply(plan("second","plan",secondKey));
        jdbc.update("UPDATE agent_business_reservation SET expires_at=1 WHERE id=?",second.id());
        assertThrows(BusinessGovernanceException.class,()->apply(plan("third","plan",key)));
        jdbc.update("UPDATE test_plan SET status='ARCHIVED'");
        jdbc.update("UPDATE functional_case SET update_time=21");
        jdbc.update("DELETE FROM functional_case_data_requirement");
        when(projects.authorize("p",false,"PROJECT_TEST_PLAN:READ",null)).thenThrow(AgentBusinessAccess.denied());
        Item replay=apply(plan("second","plan",secondKey));
        assertEquals("EXPIRED",replay.state());
        assertEquals("plan",replay.planId());
        assertEquals("c",replay.caseId());
        assertEquals(20L,replay.caseRevision());
        assertEquals("RELEASED",apply(change(replay,"VERIFY_UNUSED")).state());
    }

    @Test void simultaneousDifferentInstancesCannotExceedQuantity() throws Exception {
        planData();
        var start=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var results=new ArrayList<Future<String>>();
            for(var command:List.of(plan("first","plan",key),plan("second","plan",secondKey)))
                results.add(pool.submit(()->{
                    start.await(10,TimeUnit.SECONDS);
                    try { return apply(command).state(); }
                    catch(BusinessGovernanceException ex) { return ex.code(); }
                }));
            assertEquals(Set.of("HELD","RESERVATION_QUANTITY_CONFLICT"),Set.of(results.get(0).get(),results.get(1).get()));
        }
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM agent_business_reservation",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM agent_business_reservation_event",Integer.class));
    }

    @Test void httpBindingAndReadback() throws Exception {
        planData();
        var mvc=MockMvcBuilders.standaloneSetup(new ReservationController(service))
                .setControllerAdvice(new ResultResponseBodyAdvice()).build();
        mvc.perform(post("/ai/reservations").contentType("application/json")
                        .content(DataAssetJson.mapper().writeValueAsString(plan("http","plan",key))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.planId").value("plan"))
                .andExpect(jsonPath("$.data.caseId").value("c")).andExpect(jsonPath("$.data.caseRevision").value(20));
        mvc.perform(get("/api/ai/reservations").param("projectId","p"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].planId").value("plan"))
                .andExpect(jsonPath("$.data[0].caseRevision").value(20));
    }
    @Test void httpReadAndReceiptConflict() throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(new ReservationController(service))
            .setControllerAdvice(new ResultResponseBodyAdvice()).build();
        var json=DataAssetJson.mapper();
        mvc.perform(post("/api/ai/reservations").contentType("application/json")
                .content(json.writeValueAsString(reserve("first","one"))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("HELD"))
            .andExpect(jsonPath("$.data.sourceObjectId").doesNotExist());
        mvc.perform(get("/ai/reservations").param("projectId","p"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].assetId").value("one"));
        mvc.perform(post("/ai/reservations").contentType("application/json")
                .content(json.writeValueAsString(reserve("first","two"))))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RESERVATION_REQUEST_CONFLICT"))
            .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test void competeAcrossAssets() throws Exception {
        var start=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var results=new ArrayList<Future<String>>();
            for(String asset:List.of("one","two")) results.add(pool.submit(() -> {
                start.await(10,TimeUnit.SECONDS);
                try { return apply(reserve(asset,asset)).state(); }
                catch(BusinessGovernanceException ex) { return ex.code(); }
            }));
            assertEquals(Set.of("HELD","RESERVATION_BUSY_CONFLICT"),Set.of(results.get(0).get(),results.get(1).get()));
        }
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM agent_business_reservation_event",Integer.class));
        assertEquals("HELD",apply(reserve("independent","three")).state());
    }

    @Test void unknownReceiptAndReplay() {
        var input=reserve("first","one");
        var held=apply(input);
        assertEquals(held,apply(input));
        assertThrows(BusinessGovernanceException.class,()->apply(reserve("first","two")));
        var unknown=apply(change(held,"UNKNOWN"));
        assertEquals("UNKNOWN",unknown.state());
        assertThrows(BusinessGovernanceException.class,()->apply(change(held,"RELEASE")));
        assertThrows(BusinessGovernanceException.class,()->apply(reserve("second","two")));
        assertEquals("RELEASED",apply(change(unknown,"VERIFY_UNUSED")).state());
        assertEquals("RELEASED",apply(input).state());
        var next=apply(reserve("second","two"));
        assertEquals("CONSUMED",apply(change(next,"CONSUME")).state());
        assertThrows(BusinessGovernanceException.class,()->apply(reserve("third","one")));
        assertEquals("two",jdbc.queryForObject("SELECT asset_id FROM data_asset_record_usage",String.class));
    }

    @Test void deleteBlockedByActiveCaseRevisionAndUnconfirmedReservation() {
        jdbc.execute("CREATE TABLE functional_case(id VARCHAR, project_id VARCHAR, deleted INT, update_time BIGINT)");
        jdbc.execute("CREATE TABLE functional_case_data_requirement(case_id VARCHAR, project_id VARCHAR, organization_id VARCHAR, asset_id VARCHAR, case_revision BIGINT)");
        jdbc.execute("INSERT INTO functional_case VALUES ('c','p',0,20)");
        jdbc.execute("INSERT INTO functional_case_data_requirement VALUES ('c','p','org','one',20)");
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->DataAssetService.checkQualityReferences(jdbc,"org","one"));
        jdbc.update("UPDATE functional_case SET update_time=21");
        DataAssetService.checkQualityReferences(jdbc,"org","one");
        var held=apply(reserve("first","one"));
        jdbc.update("UPDATE agent_business_reservation SET expires_at=1");
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->DataAssetService.checkQualityReferences(jdbc,"org","one"));
        apply(change(held,"VERIFY_UNUSED"));
        DataAssetService.checkQualityReferences(jdbc,"org","one");
    }

    @Test void expiredCannotBeUsed() {
        var held=apply(reserve("first","one"));
        jdbc.update("UPDATE agent_business_reservation SET expires_at=1");
        assertEquals("EXPIRED",service.list("p",1).getFirst().state());
        assertThrows(BusinessGovernanceException.class,()->apply(change(held,"CONSUME")));
        assertThrows(BusinessGovernanceException.class,()->apply(reserve("second","two")));
        assertEquals("CONSUMED",apply(change(held,"VERIFY_USED")).state());
    }

    @Test void actorAndEnvironmentBoundary() {
        jdbc.update("UPDATE ai_environment_execution_profile SET environment_type='PRODUCTION'");
        assertThrows(BusinessGovernanceException.class,()->apply(reserve("bad","one")));
        jdbc.update("UPDATE ai_environment_execution_profile SET environment_type='TEST'");
        var held=apply(reserve("first","one"));
        actor("b");
        assertTrue(service.list("p",1).isEmpty());
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->apply(change(held,"RELEASE")));
        verify(global,atLeastOnce()).authorize("p","TEST_DATA_ASSET:READ+UPDATE");
        verify(projects,atLeastOnce()).authorize("p",true,"AI_EXECUTION:RUN",null);
    }
}
