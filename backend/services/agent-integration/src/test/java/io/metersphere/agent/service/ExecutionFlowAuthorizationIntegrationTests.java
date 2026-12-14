package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import io.metersphere.agent.security.*;
import io.metersphere.agent.tool.*;
import io.metersphere.agent.tool.functional.ExecutionFlowTools;
import io.metersphere.system.domain.AgentToken;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

/** Local integration: production MCP dispatch, RBAC, ownership, transactions and SQL.
 * Project identity resolver and rate limiter are isolated adapters; no network/filter claim. */
class ExecutionFlowAuthorizationIntegrationTests {
  ExecutionPlanServiceTests fixture;
  JdbcTemplate db;
  ExecutionPlanService plans;
  ExecutionAdviceService advice;
  AgentMcpStreamableService gateway;
  List<AgentMcpToolHandler> handlers;
  <T> T transactional(T target) {
    var proxy=new ProxyFactory(target);proxy.setProxyTargetClass(true);
    proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(db.getDataSource()),new AnnotationTransactionAttributeSource()));
    return (T)proxy.getProxy();
  }
  @BeforeEach void setup() throws Exception {
    fixture=new ExecutionPlanServiceTests(){@Override javax.sql.DataSource database(){return new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1","sa","");}};
    fixture.setup();db=fixture.jdbc;
    db.execute("ALTER TABLE project ADD organization_id VARCHAR(64) DEFAULT 'org'");
    db.execute("ALTER TABLE project ADD deleted BOOLEAN DEFAULT FALSE");db.execute("ALTER TABLE project ADD enable BOOLEAN DEFAULT TRUE");
    db.execute("ALTER TABLE external_executor_session ADD actor_id VARCHAR(64) DEFAULT 'actor'");
    db.execute("ALTER TABLE external_executor_session ADD token_id VARCHAR(64) DEFAULT 'token'");
    db.execute("CREATE TABLE organization(id VARCHAR(64),enable BOOLEAN,deleted BOOLEAN)");db.update("INSERT INTO organization VALUES('org',TRUE,FALSE)");
    db.execute("CREATE TABLE user(id VARCHAR(64),enable BOOLEAN,deleted BOOLEAN)");db.update("INSERT INTO user VALUES('actor',TRUE,FALSE)");
    db.execute("CREATE TABLE user_role(id VARCHAR(64),type VARCHAR(64),enabled BOOLEAN)");
    db.execute("CREATE TABLE user_role_relation(user_id VARCHAR(64),role_id VARCHAR(64),source_id VARCHAR(64))");
    db.execute("CREATE TABLE user_role_permission(role_id VARCHAR(64),permission_id VARCHAR(64))");
    db.update("INSERT INTO user_role VALUES('executor','PROJECT',TRUE),('knowledge','ORGANIZATION',TRUE)");
    db.update("INSERT INTO user_role_relation VALUES('actor','executor','p'),('actor','knowledge','org')");
    for(String p:List.of("AI_EXECUTION:READ","AI_EXECUTION:RUN","AI_EXECUTION:ADMIN"))db.update("INSERT INTO user_role_permission VALUES('executor',?)",p);
    for(String p:List.of("BUSINESS_ASSET:READ","BUSINESS_ASSET:WRITE"))db.update("INSERT INTO user_role_permission VALUES('knowledge',?)",p);
    db.execute("CREATE TABLE agent_token(id VARCHAR(64),user_id VARCHAR(64),enable BOOLEAN,status VARCHAR(24),revoked_at BIGINT,expire_time BIGINT,project_ids VARCHAR(1000),scopes VARCHAR(1000))");
    db.update("INSERT INTO agent_token VALUES('token','actor',TRUE,'ACTIVE',NULL,NULL,'[\"p\"]','[]')");
    var token=new AgentToken();token.setId("token");token.setUserId("actor");token.setScopes("[]");AgentTokenContext.set(token);
    var business=new AgentBusinessAccess(db);var reuse=new AgentExecutionReuseAccess(db,business);
    var external=transactional(new ExternalExecutorService(db,new BusinessAssetService(db,business)));
    var repository=new ExecutionFlowRepository(db);
    plans=transactional(new ExecutionPlanService(repository,external,reuse,Clock.systemUTC()));
    var activity=transactional(new ExecutionActivityService(plans,repository));
    advice=transactional(new ExecutionAdviceService(plans,activity,repository));
    var metrics=new ExecutionFlowMetricsService(plans,repository);
    handlers=new ArrayList<>();var tools=new ExecutionFlowTools();
    for(var method:ExecutionFlowTools.class.getDeclaredMethods())if(method.isAnnotationPresent(org.springframework.context.annotation.Bean.class))handlers.add((AgentMcpToolHandler)method.invoke(tools,plans,activity,advice,metrics));
    gateway=new AgentMcpStreamableService();
    var projects=mock(AgentProjectService.class);when(projects.resolveProjectId(anyString())).thenAnswer(i->i.getArgument(0));
    var rate=mock(AgentTokenRateLimiter.class);when(rate.tryAcquireTool(anyString(),anyString())).thenReturn(true);
    ReflectionTestUtils.setField(gateway,"agentTokenRateLimiter",rate);
    ReflectionTestUtils.setField(gateway,"runtimeRoleAccess",new AgentRuntimeRoleAccess(db,business,projects));
    ReflectionTestUtils.setField(gateway,"agentMcpToolRegistry",new AgentMcpToolRegistry(handlers));
    ReflectionTestUtils.setField(gateway,"safeErrorMapper",new AgentSafeErrorMapper());
    // Generic cache deliberately absent: execution-flow must use its own resource-owned receipts.
  }
  @AfterEach void clear(){AgentTokenContext.clear();}
  Map<String,Object> raw(String action,Map<String,Object> args){return gateway.handle(Map.of("id",1,"method","tools/call","params",Map.of("name","metersphere.execution_flow."+action,"arguments",args)));}
  Map<String,Object> success(String action,Map<String,Object> args){var reply=raw(action,args);assertFalse(reply.containsKey("error"),reply::toString);return (Map<String,Object>)((Map<?,?>)((Map<?,?>)reply.get("result")).get("structuredContent")).get("result");}
  void denied(String action,Map<String,Object> args){var reply=raw(action,args);assertTrue(reply.containsKey("error"),reply::toString);var data=(Map<?,?>)((Map<?,?>)reply.get("error")).get("data");assertEquals("AGENT_RESOURCE_NOT_ACCESSIBLE",data.get("code"));}
  Map<String,Object> planArgs(){return fixture.req("permission-plan",0,Map.of("seal",true,"capabilities",Map.of("protocol","execution-flow.v1","activityCoverage","ACTION_SUMMARY"),"items",List.of(fixture.item("a",List.of()),fixture.item("b",List.of()))));}
  void seed(){success("plan_save",planArgs());}
  void revoke(String permission){db.update("DELETE FROM user_role_permission WHERE permission_id=?",permission);}
  @Test void allNineToolsDispatchThroughRealPermissionsAndPersistedFlow() {
    seed();assertEquals(1,success("plan_get",fixture.identity).get("revision"));
    success("transition",fixture.req("suspend-a",1,Map.of("itemKey","a","from","PENDING","to","SUSPENDED","suspension",Map.of("missingCondition","fixture","requiredSupport","fixture","recoverySteps","read back","evidenceRefs",List.of("event-1")))));
    success("transition",fixture.req("ready-b",2,Map.of("itemKey","b","from","PENDING","to","READY")));
    advice.savePolicy(Map.of("projectId","p","requestId","policy","expectedRevision",0,"mode","ADVISE"));
    success("activity_append",Map.of("projectId","p","sessionId","s","requestId","activity","events",List.of(Map.of("clientEventId","read","sequence",1,"itemKey","b","kind","READ_CONTEXT","progressKind","NONE","operationFingerprint","fixture","purpose","verify"))));
    var boundary=success("boundary",Map.of("projectId","p","sessionId","s","requestId","boundary","boundaryId","case-end","kind","CASE_END","progressRevision",3));
    var delivered=(List<Map<String,Object>>)boundary.get("advice");assertEquals(1,delivered.size());
    var pending=(List<Map<String,Object>>)success("advice_list",fixture.identity).get("items");assertEquals(1,pending.size());
    success("advice_respond",Map.of("projectId","p","sessionId","s","requestId","response","expectedRevision",1,"adviceId",pending.getFirst().get("id"),"outcome","DEFERRED","reasonCategory","NECESSARY_WORK","reason","Finish current independent check"));
    assertEquals(false,success("completion_review",fixture.identity).get("canFinish"));
    assertEquals(2,success("metrics_get",fixture.identity).get("originalTotal"));
  }
  @Test void readOnlyRoleCanReadButEveryWriterIsDeniedBeforeDispatch(){seed();revoke("AI_EXECUTION:RUN");for(var h:handlers)if(h.readOnlyHint())success(h.name().substring("metersphere.execution_flow.".length()),fixture.identity);else denied(h.name().substring("metersphere.execution_flow.".length()),fixture.req("denied",1,Map.of()));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM agent_execution_flow_receipt",Integer.class));}
  @Test void readRoleRevocationBlocksAllFourReadTools(){seed();revoke("AI_EXECUTION:READ");for(var h:handlers)if(h.readOnlyHint())denied(h.name().substring("metersphere.execution_flow.".length()),fixture.identity);}
  @Test void replayRechecksCurrentRoleInsteadOfReturningOldSuccess(){seed();revoke("AI_EXECUTION:RUN");denied("plan_save",planArgs());assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM agent_execution_flow_receipt",Integer.class));}
  @Test void whitelistChangesApplyToExistingContextAndOldReceipts(){seed();db.update("UPDATE agent_token SET project_ids='[\"outside\"]'");denied("plan_get",fixture.identity);denied("plan_save",planArgs());}
  @Test void expiredRevokedDisabledAndChangedIdentityCannotReplay(){seed();for(String update:List.of("expire_time=1","revoked_at=1","enable=FALSE","user_id='other'")){db.update("UPDATE agent_token SET expire_time=NULL,revoked_at=NULL,enable=TRUE,user_id='actor'");db.update("UPDATE agent_token SET "+update);denied("plan_get",fixture.identity);denied("plan_save",planArgs());}}
  @Test void sameUserDifferentTokenCannotReadOrWriteAnotherSession(){seed();db.update("INSERT INTO agent_token VALUES('second','actor',TRUE,'ACTIVE',NULL,NULL,'[\"p\"]','[]')");var second=new AgentToken();second.setId("second");second.setUserId("actor");AgentTokenContext.set(second);denied("plan_get",fixture.identity);denied("plan_save",planArgs());}
  @Test void projectAndActorMismatchesNeverExposeSession(){seed();denied("plan_get",Map.of("projectId","outside","sessionId","s"));db.update("UPDATE external_executor_session SET actor_id='other'");denied("metrics_get",fixture.identity);}
  @Test void policyWriteRequiresAdminEvenForExecutionRunner(){seed();revoke("AI_EXECUTION:ADMIN");assertThrows(RuntimeException.class,()->advice.savePolicy(Map.of("projectId","p","requestId","policy-denied","expectedRevision",0,"mode","ADVISE")));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM agent_execution_flow_policy",Integer.class));assertEquals("OBSERVE",advice.policy(Map.of("projectId","p")).get("mode"));}
  @Test void missingIdentityAndDisabledAccountAreDenied(){seed();AgentTokenContext.clear();assertTrue(raw("plan_get",fixture.identity).containsKey("error"));var token=new AgentToken();token.setId("token");token.setUserId("actor");AgentTokenContext.set(token);db.update("UPDATE user SET enable=FALSE");denied("plan_get",fixture.identity);}
  @Test void sharedNativeAndNodeRequestFixturesHaveSameSchemaAcceptance() throws Exception {var data=ExecutionFlowSupport.read(java.nio.file.Files.readString(java.nio.file.Path.of("../../../metersphere-mcp/test/fixtures/execution-flow-requests.json")));for(String kind:List.of("valid","invalid"))for(var fixture:ExecutionFlowSupport.items(data.get(kind),100)){var handler=handlers.stream().filter(h->h.name().equals("metersphere.execution_flow."+fixture.get("action"))).findFirst().orElseThrow();var args=(Map<String,Object>)fixture.get("arguments");if(kind.equals("valid"))assertDoesNotThrow(()->AgentMcpArgumentValidation.validate(handler.inputSchema(),args));else assertThrows(RuntimeException.class,()->AgentMcpArgumentValidation.validate(handler.inputSchema(),args));}}
  @Test void unregisteredUppercaseFailureCannotLeakThroughFlowMcpErrorOrLogs(){var outer=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(AgentMcpStreamableService.class);var inner=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(ExecutionFlowDiagnostics.class);var sink=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();sink.start();outer.addAppender(sink);inner.addAppender(sink);try{var handler=mock(AgentMcpToolHandler.class);when(handler.name()).thenReturn("metersphere.execution_flow.plan_get");when(handler.readOnlyHint()).thenReturn(true);when(handler.requiredScope()).thenReturn("USER_RBAC");when(handler.execute(anyMap())).thenAnswer(i->ExecutionFlowDiagnostics.invoke(i.getArgument(0),"PLAN_GET",()->{throw new io.metersphere.sdk.exception.MSException("PRIVATE_CREDENTIAL");}));ReflectionTestUtils.setField(gateway,"agentMcpToolRegistry",new AgentMcpToolRegistry(List.of(handler)));var reply=raw("plan_get",fixture.identity);var data=(Map<?,?>)((Map<?,?>)reply.get("error")).get("data");assertEquals("AI_EXECUTION_INTERNAL_ERROR",data.get("code"));assertFalse(reply.toString().contains("PRIVATE_CREDENTIAL"));for(var event:sink.list)assertFalse(event.getFormattedMessage().contains("PRIVATE_CREDENTIAL"));}finally{outer.detachAppender(sink);inner.detachAppender(sink);sink.stop();}}
  @Test void webSessionUsesCurrentDatabaseRolesForReadAndPolicyWrite(){seed();AgentTokenContext.clear();try(var sessions=mockStatic(io.metersphere.system.utils.SessionUtils.class);var security=mockStatic(org.apache.shiro.SecurityUtils.class)){var subject=mock(org.apache.shiro.subject.Subject.class);when(subject.isAuthenticated()).thenReturn(true);security.when(org.apache.shiro.SecurityUtils::getSubject).thenReturn(subject);sessions.when(io.metersphere.system.utils.SessionUtils::getUserId).thenReturn("actor");sessions.when(io.metersphere.system.utils.SessionUtils::getCurrentOrganizationId).thenReturn("org");assertEquals(2,new ExecutionFlowMetricsService(plans,new ExecutionFlowRepository(db)).get(fixture.identity).get("originalTotal"));revoke("AI_EXECUTION:ADMIN");assertThrows(RuntimeException.class,()->advice.savePolicy(Map.of("projectId","p","requestId","web-admin-denied","expectedRevision",0,"mode","ADVISE")));revoke("AI_EXECUTION:READ");assertThrows(RuntimeException.class,()->plans.get(fixture.identity));}}
  @Test void registeredGatewayRateLimitConflictAndMissingToolKeepRecoveryContracts(){var rate=(AgentTokenRateLimiter)ReflectionTestUtils.getField(gateway,"agentTokenRateLimiter");when(rate.tryAcquireTool(anyString(),anyString())).thenReturn(false);var limited=(Map<?,?>)((Map<?,?>)raw("plan_get",fixture.identity).get("error")).get("data");assertEquals("AGENT_RATE_LIMITED",limited.get("code"));assertEquals(true,((Map<?,?>)limited.get("details")).get("retryable"));assertEquals("RETRY_ORIGINAL_REQUEST",((Map<?,?>)limited.get("details")).get("nextAction"));when(rate.tryAcquireTool(anyString(),anyString())).thenReturn(true);var params=Map.of("id",1,"method","tools/call","params",Map.of("name","metersphere.execution_flow.plan_save","arguments",planArgs()));var conflict=(Map<?,?>)((Map<?,?>)gateway.handle(params,"different-request").get("error")).get("data");assertEquals("IDEMPOTENCY_CONFLICT",conflict.get("code"));assertEquals("QUERY_OPERATION",((Map<?,?>)conflict.get("details")).get("nextAction"));var missing=(Map<?,?>)((Map<?,?>)raw("missing",fixture.identity).get("error")).get("data");assertEquals("MCP_TOOL_NOT_FOUND",missing.get("code"));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM agent_execution_flow_receipt",Integer.class));}
  @Test void registeredProjectIdentityFailuresPreserveExistingClientMessages(){var guard=(AgentRuntimeRoleAccess)ReflectionTestUtils.getField(gateway,"runtimeRoleAccess");var projects=(AgentProjectService)ReflectionTestUtils.getField(guard,"projects");for(String code:List.of("PROJECT_IDENTITY_REQUIRED","PROJECT_IDENTITY_AMBIGUOUS")){doThrow(new io.metersphere.sdk.exception.MSException(code)).when(projects).resolveProjectId(anyString());var reply=raw("plan_get",fixture.identity);var data=(Map<?,?>)((Map<?,?>)reply.get("error")).get("data");assertEquals(code,data.get("code"));assertFalse(String.valueOf(((Map<?,?>)reply.get("error")).get("message")).contains("internal"));}assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM agent_execution_flow_receipt",Integer.class));}
}
