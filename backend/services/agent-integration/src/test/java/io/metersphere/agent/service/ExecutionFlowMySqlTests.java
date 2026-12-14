package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;

/** Explicitly enabled, isolated loopback database; never falls back to H2. */
@EnabledIfSystemProperty(named="run.mysql",matches="true")
class ExecutionFlowMySqlTests extends ExecutionPlanServiceTests {
  String schema;
  DriverManagerDataSource root;
  @Override javax.sql.DataSource database(){schema="execution_flow_"+UUID.randomUUID().toString().replace("-","");String user=System.getenv().getOrDefault("MSP_FLOW_TEST_MYSQL_USER","root"),password=System.getenv().getOrDefault("MSP_FLOW_TEST_MYSQL_PASSWORD","");root=new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13336/?useSSL=false&allowPublicKeyRetrieval=true",user,password);new JdbcTemplate(root).execute("CREATE DATABASE "+schema+" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");return new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13336/"+schema+"?useSSL=false&allowPublicKeyRetrieval=true",user,password);}
  @AfterEach void cleanup(){if(schema!=null&&schema.matches("execution_flow_[a-f0-9]{32}")&&root!=null)new JdbcTemplate(root).execute("DROP DATABASE IF EXISTS "+schema);}
  @Test void concurrentCasAllowsOnlyOneTransition() throws Exception {plan();var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));var pool=Executors.newFixedThreadPool(2);try{var ready=new CountDownLatch(1);var jobs=new ArrayList<Future<Boolean>>();for(int i=0;i<2;i++){int attempt=i;jobs.add(pool.submit(()->{ready.await();try{tx.execute(s->{var body=req("race-"+attempt,1,Map.of("itemKey","a","from","PENDING","to","READY"));return service.transition(body);});return true;}catch(BusinessGovernanceException conflict){return false;}}));}ready.countDown();int winners=0;for(var job:jobs)if(job.get(30,TimeUnit.SECONDS))winners++;assertEquals(1,winners);assertEquals(2,service.get(identity).get("revision"));}finally{pool.shutdownNow();}}
 @Test void sameRequestReplaysAfterAuthorizationSnapshotWaitsOnRunLock() throws Exception {
  plan();var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);var authorized=new CountDownLatch(2);
  org.mockito.Mockito.doAnswer(inv->{jdbc.queryForList("SELECT id FROM project WHERE id='p'");authorized.countDown();if(!authorized.await(15,TimeUnit.SECONDS))throw new IllegalStateException("authorization barrier timeout");return null;}).when(service.external).requireSession("p","s",true);
  var pool=Executors.newFixedThreadPool(2);try{var body=req("same-request",1,Map.of("itemKey","a","from","PENDING","to","READY"));var first=pool.submit(()->tx.execute(status->service.transition(body)));var second=pool.submit(()->tx.execute(status->service.transition(body)));assertEquals(first.get(30,TimeUnit.SECONDS),second.get(30,TimeUnit.SECONDS));assertEquals(2,service.get(identity).get("revision"));}finally{pool.shutdownNow();}
 }
 @Test void finishAndResumeSerializeWithoutTerminalReadyWork() throws Exception {
  plan();for(String key:List.of("a","b"))move(key,"PENDING","SUSPENDED",((Number)service.get(identity).get("revision")).intValue(),Map.of("suspension",Map.of("missingCondition","fixture","requiredSupport","fixture","recoverySteps","read back","evidenceRefs",List.of("event-1"))));
  jdbc.update("INSERT INTO external_executor_event(id,session_id,request_key,event_type) VALUES('recovery','s',?,'OBSERVATION')",ExecutionPlanService.observationRequestKey("s","a","suspension:2","RECOVERY"));var review=service.review(identity);var finish=Map.<String,Object>of("outcome","BLOCKED","flowPlanRevision",review.get("planRevision"),"completionReviewHash",review.get("reviewHash"),"results",List.of(Map.of("key","a","result","NOT_EXECUTED"),Map.of("key","b","result","NOT_EXECUTED")));
  var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);try{
   var finishing=pool.submit(()->{start.await();try{return tx.execute(status->{service.repository.lockRun("p","s",true);service.validateFinish("p","s",finish);jdbc.update("UPDATE agent_run_lifecycle SET phase='TERMINAL' WHERE session_id='s'");return true;});}catch(BusinessGovernanceException conflict){return false;}});
   var resuming=pool.submit(()->{start.await();try{return tx.execute(status->{move("a","SUSPENDED","READY",3,Map.of("resumeObservationRef","recovery"));return true;});}catch(BusinessGovernanceException conflict){return false;}});start.countDown();boolean ended=finishing.get(30,TimeUnit.SECONDS),resumed=resuming.get(30,TimeUnit.SECONDS);assertNotEquals(ended,resumed);if(ended)assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM agent_execution_flow_item WHERE state='READY'",Integer.class));
  }finally{pool.shutdownNow();}
 }
}
