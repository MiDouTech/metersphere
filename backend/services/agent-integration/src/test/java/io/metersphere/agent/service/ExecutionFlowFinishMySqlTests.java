package io.metersphere.agent.service;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named="run.mysql",matches="true")
class ExecutionFlowFinishMySqlTests {
 String schema;DriverManagerDataSource admin;AgentRunLifecycleTests fixture;JdbcTemplate jdbc;
 @BeforeEach void setup() throws Exception {
  fixture=new AgentRunLifecycleTests(){@Override javax.sql.DataSource database(){schema="flow_finish_"+UUID.randomUUID().toString().replace("-","");admin=new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13336/?useSSL=false&allowPublicKeyRetrieval=true","root","");new JdbcTemplate(admin).execute("CREATE DATABASE "+schema+" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");return new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13336/"+schema+"?useSSL=false&allowPublicKeyRetrieval=true","root","");}};
  fixture.setup();jdbc=fixture.jdbc;jdbc.execute("CREATE TABLE project(id VARCHAR(64) PRIMARY KEY)");jdbc.update("INSERT INTO project VALUES('p')");jdbc.execute("ALTER TABLE external_executor_event ADD request_key VARCHAR(128),ADD evidence_id VARCHAR(64)");
  for(String migration:List.of("V3.7.2_174__execution_reuse_packages.sql","V3.7.2_175__execution_flow_guidance.sql"))for(String sql:Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/"+migration)).split(";"))if(!sql.isBlank())jdbc.execute(sql);
 }
 @AfterEach void cleanup(){AgentTokenContext.clear();if(schema!=null&&schema.matches("flow_finish_[a-f0-9]{32}")&&admin!=null)new JdbcTemplate(admin).execute("DROP DATABASE IF EXISTS "+schema);}
 void token(){var token=new AgentToken();token.setId("t");token.setUserId("u");AgentTokenContext.set(token);}
 @Test void actualFinishSeesProgressCommittedAfterItsAuthorizationSnapshot() throws Exception {
  fixture.start();fixture.service.update("p","s","execute",Map.of("expectedRevision",1,"phase","EXECUTING","scope",List.of("a")));
  var access=mock(AgentExecutionReuseAccess.class);when(access.authorize(anyString(),anyBoolean(),anyString(),anyString())).thenReturn("u");var plans=BusinessAssetTransactionProxy.wrap(new ExecutionPlanService(new ExecutionFlowRepository(jdbc),mock(ExternalExecutorService.class),access),jdbc);
  Object lifecycleTarget=org.springframework.test.util.AopTestUtils.getUltimateTargetObject(fixture.service);org.springframework.test.util.ReflectionTestUtils.setField(lifecycleTarget,"executionFlow",plans);
  var identity=Map.<String,Object>of("projectId","p","sessionId","s");var save=new LinkedHashMap<>(identity);save.putAll(Map.of("requestId","plan","expectedRevision",0,"seal",true,"items",List.of(Map.of("itemKey","a","state","PENDING","dependencies",List.of(),"steps",List.of(Map.of("stepKey","one","required",true,"state","PENDING","expectedHash","a".repeat(64)))))));plans.savePlan(save);
  int revision=1;for(String[] edge:List.of(new String[]{"PENDING","READY"},new String[]{"READY","RUNNING"})){var move=new LinkedHashMap<>(identity);move.putAll(Map.of("requestId","move-"+revision,"expectedRevision",revision++,"itemKey","a","from",edge[0],"to",edge[1]));plans.transition(move);}
  jdbc.update("INSERT INTO external_executor_event(id,session_id,event_type,stage,outcome,create_time,request_key) VALUES('step','s','OBSERVATION','FLOW','PASSED',?,?)",System.currentTimeMillis(),ExecutionPlanService.observationRequestKey("s","a","one","STEP_RESULT"));var complete=new LinkedHashMap<>(identity);complete.putAll(Map.of("requestId","complete","expectedRevision",3,"itemKey","a","from","RUNNING","to","COMPLETED","stepResults",List.of(Map.of("stepKey","one","verdict","PASS","observationRef","step"))));plans.transition(complete);var review=plans.review(identity);
  var progress=new AgentExecutionProgressService(jdbc,new AgentExecutionPackageService(jdbc,access),mock(ExternalExecutorService.class),mock(AgentTaskClaimService.class));var progressArgs=new LinkedHashMap<String,Object>(Map.of("projectId","p","sourceType","EXTERNAL_SESSION","sourceId","s","ownerKey","owner-123456789012345678901234567890"));progress.claim(progressArgs);progressArgs.putAll(Map.of("requestId","unknown","expectedRevision",0,"state",ExecutionFlowSupport.read(Files.readString(Path.of("../../../metersphere-mcp/test/fixtures/composition-progress.json")))));
  var written=new CountDownLatch(1);var snapshot=new CountDownLatch(1);doAnswer(inv->{jdbc.queryForList("SELECT id FROM project WHERE id='p'");snapshot.countDown();return null;}).when(fixture.external).requireSession("p","s",true);
  var pool=Executors.newFixedThreadPool(2);try{
   var updating=pool.submit(()->{token();try{return new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).execute(status->{progress.save(progressArgs);written.countDown();try{assertTrue(snapshot.await(15,TimeUnit.SECONDS));}catch(InterruptedException e){throw new IllegalStateException(e);}return true;});}finally{AgentTokenContext.clear();}});
   var finishing=pool.submit(()->{token();try{assertTrue(written.await(15,TimeUnit.SECONDS));try{fixture.service.finish("p","s","finish",Map.of("expectedRevision",2,"outcome","SUCCESS","retention","real references","flowPlanRevision",review.get("planRevision"),"completionReviewHash",review.get("reviewHash"),"results",List.of(Map.of("key","a","result","PASS","actual","real observed assertion"))));return "ALLOWED";}catch(BusinessGovernanceException rejected){return rejected.code();}}finally{AgentTokenContext.clear();}});
   assertTrue(updating.get(30,TimeUnit.SECONDS));assertEquals("FLOW_REMAINING_WORK",finishing.get(30,TimeUnit.SECONDS));assertEquals("EXECUTING",jdbc.queryForObject("SELECT phase FROM agent_run_lifecycle WHERE session_id='s'",String.class));
  }finally{pool.shutdownNow();}
 }
}
