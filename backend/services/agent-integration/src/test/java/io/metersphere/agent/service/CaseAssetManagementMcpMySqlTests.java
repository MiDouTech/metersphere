package io.metersphere.agent.service;
import io.metersphere.functional.asset.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
import io.metersphere.system.dto.sdk.SessionUser;
import io.metersphere.functional.asset.dto.CaseAssetSystemRequest;
import io.metersphere.functional.hub.service.DefaultHubModuleResolver;
import io.metersphere.system.service.DefaultHubProjectService;
import io.metersphere.system.utils.SessionUtils;
import io.metersphere.system.uid.IDGenerator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.interceptor.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.aop.framework.ProxyFactory;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
@EnabledIfSystemProperty(named="quality.mysql",matches="true")
class CaseAssetManagementMcpMySqlTests {
 final String schema="case_mcp_"+UUID.randomUUID().toString().replace("-","");
 JdbcTemplate admin,jdbc;TransactionTemplate tx;CaseAssetSystemService service;
 ExecutorService executor;
 @BeforeEach void setup(){
  String server="jdbc:mysql://127.0.0.1:13326/",options="?useSSL=false&allowPublicKeyRetrieval=true";
  admin=new JdbcTemplate(new DriverManagerDataSource(server+options,"root","quality-test-only"));admin.execute("CREATE DATABASE "+schema);
  var ds=new DriverManagerDataSource(server+schema+options,"root","quality-test-only");jdbc=new JdbcTemplate(ds);var manager=new DataSourceTransactionManager(ds);tx=new TransactionTemplate(manager);
  jdbc.execute("CREATE TABLE project(id varchar(255) primary key,organization_id varchar(255),deleted int,enable int)");
  jdbc.execute("CREATE TABLE case_asset_catalog(id varchar(255),organization_id varchar(255),hub_module_id varchar(255),deleted int)");
  jdbc.execute("CREATE TABLE functional_case_module(id varchar(255),project_id varchar(255),parent_id varchar(255))");
  jdbc.execute("CREATE TABLE functional_case(id varchar(255) primary key,project_id varchar(255),module_id varchar(255),system_id varchar(255),system_module_id varchar(255),deleted int,update_user varchar(255),update_time bigint)");
  jdbc.execute("CREATE TABLE functional_business_system(id varchar(255) primary key,workspace_id varchar(255),name varchar(255),enabled int,create_user varchar(255),update_user varchar(255),create_time bigint,update_time bigint,UNIQUE(workspace_id,name))");
  jdbc.execute("CREATE TABLE functional_system_module(id varchar(255) primary key,workspace_id varchar(255),system_id varchar(255),name varchar(255),parent_id varchar(255),pos bigint,create_user varchar(255),update_user varchar(255),create_time bigint,update_time bigint,UNIQUE(system_id,parent_id,name))");
  jdbc.execute("CREATE TABLE functional_case_system_relation(id varchar(255) primary key,case_id varchar(255),system_id varchar(255),system_module_id varchar(255),create_user varchar(255),create_time bigint,UNIQUE(case_id,system_id))");
  jdbc.update("INSERT INTO project VALUES('hub','org',0,1)");jdbc.update("INSERT INTO case_asset_catalog VALUES('catalog','org','root',0)");
  jdbc.update("INSERT INTO functional_case_module VALUES('root','hub','NONE'),('child','hub','root')");
  jdbc.update("INSERT INTO functional_case VALUES('asset','hub','child',null,null,0,null,0),('foreign','other','child',null,null,0,null,0)");
  jdbc.update("INSERT INTO functional_business_system VALUES('system','org','system',1,'user','user',0,0)");
  var target=new CaseAssetSystemService();ReflectionTestUtils.setField(target,"jdbcTemplate",jdbc);
  var resolver=new DefaultHubModuleResolver();ReflectionTestUtils.setField(resolver,"jdbcTemplate",jdbc);ReflectionTestUtils.setField(target,"defaultHubModuleResolver",resolver);
  var hub=mock(DefaultHubProjectService.class);when(hub.getDefaultProjectId()).thenReturn("hub");ReflectionTestUtils.setField(target,"defaultHubProjectService",hub);
  var factory=new ProxyFactory(target);factory.setProxyTargetClass(true);factory.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));service=(CaseAssetSystemService)factory.getProxy();
  executor=Executors.newFixedThreadPool(2);
 }
 @AfterEach void cleanup() throws Exception {
  if(executor!=null){executor.shutdownNow();assertTrue(executor.awaitTermination(15,TimeUnit.SECONDS));}
  if(admin!=null && schema.matches("case_mcp_[a-f0-9]{32}"))admin.execute("DROP DATABASE "+schema);
 }

 @Test void nativeActionsCommitWithReceiptsAndRollbackOnClassificationFault() throws Exception {
  assertEquals(java.nio.file.Path.of(System.getProperty("quality.mysql.datadir")).toRealPath(),java.nio.file.Path.of(admin.queryForObject("SELECT @@datadir",String.class)).toRealPath());
  jdbc.execute("CREATE TABLE agent_idempotency_record(id varchar(64) PRIMARY KEY,token_id varchar(64),tool_name varchar(255),request_id varchar(128),request_hash varchar(128),create_time bigint,status varchar(32),hash_version varchar(64),identity_version varchar(64),response_json longtext,completed_time bigint,UNIQUE(token_id,tool_name,request_id)) COLLATE utf8mb4_general_ci");
  var access=mock(GlobalAssetAccess.class);when(access.authorize(anyString(),anyString())).thenReturn(new GlobalAssetAccess.Scope("org","user"));
  var validator=mock(jakarta.validation.Validator.class);when(validator.validate(any())).thenReturn(Set.of());
  var operations=new AgentOperationExecutor(jdbc,new DataSourceTransactionManager(jdbc.getDataSource()));
  var nativeService=new CaseAssetManagementMcpService(mock(CaseAssetService.class),service,mock(CaseAssetBatchService.class),access,operations,jdbc,new ObjectMapper(),validator,mock(CaseAssetExportAccess.class),mock(io.metersphere.functional.service.FunctionalCaseFileService.class),mock(io.metersphere.functional.service.FunctionalCaseExportTaskService.class));
  var token=new AgentToken();token.setId("token");token.setUserId("user");AgentTokenContext.set(token);
  var user=mock(SessionUser.class);when(user.getId()).thenReturn("user");
  try(var session=mockStatic(SessionUtils.class);var ids=mockStatic(IDGenerator.class)) {
   session.when(SessionUtils::getCurrentOrganizationId).thenReturn("org");session.when(SessionUtils::getUser).thenReturn(user);session.when(SessionUtils::getUserId).thenReturn("user");ids.when(IDGenerator::nextStr).thenAnswer(i->UUID.randomUUID().toString());
   var create=args("system_create","create",Map.of("name","new system"));
   var result=(Map<?,?>)nativeService.execute(create);String systemId=((Map<?,?>)result.get("result")).get("id").toString();
   var conflict=args("system_create","create",Map.of("name","different"));assertThrows(Exception.class,()->nativeService.execute(conflict));
   assertEquals(result,nativeService.execute(create));assertEquals(1L,jdbc.queryForObject("SELECT COUNT(*) FROM functional_business_system WHERE name='new system'",Long.class));
   ReflectionTestUtils.setField(nativeService,"writesEnabled",false);
   assertEquals(result,nativeService.execute(create),"closed gate must permit authorized durable success replay");
   var gated=assertThrows(io.metersphere.sdk.exception.MSException.class,()->nativeService.execute(args("system_create","closed-gate",Map.of("name","must not exist"))));
   assertEquals("MCP_BUSINESS_WRITE_DISABLED",gated.getMessage());
   assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM functional_business_system WHERE name='must not exist'",Long.class));
   assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM agent_idempotency_record WHERE request_id='closed-gate'",Long.class));
   assertDoesNotThrow(()->nativeService.execute(Map.of("sourceProjectId","p","action","systems")));
   ReflectionTestUtils.setField(nativeService,"writesEnabled",true);
   var update=args("system_update","update",Map.of("name","renamed"));update.put("id",systemId);nativeService.execute(update);
   var module=args("module_create","module",Map.of("name","module"));module.put("systemId",systemId);var moduleResult=(Map<?,?>)nativeService.execute(module);String moduleId=((Map<?,?>)moduleResult.get("result")).get("id").toString();
   var classify=args("classify","classify",Map.of("ids",List.of("asset"),"systemId",systemId,"moduleId",moduleId));nativeService.execute(classify);
   assertEquals(systemId,jdbc.queryForObject("SELECT system_id FROM functional_case WHERE id='asset'",String.class));
   assertEquals(1L,jdbc.queryForObject("SELECT COUNT(*) FROM functional_case_system_relation WHERE case_id='asset'",Long.class));
   var foreign=args("classify","foreign",Map.of("ids",List.of("foreign"),"systemId",systemId));assertThrows(Exception.class,()->nativeService.execute(foreign));
   jdbc.execute("CREATE TRIGGER fail_relation BEFORE INSERT ON functional_case_system_relation FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='private-body-sentinel'");
   var fault=args("classify","fault",Map.of("ids",List.of("asset"),"systemId",systemId));assertThrows(Exception.class,()->nativeService.execute(fault));
   assertEquals(moduleId,jdbc.queryForObject("SELECT system_module_id FROM functional_case WHERE id='asset'",String.class));
   assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM agent_idempotency_record WHERE request_id='fault'",Long.class));
   jdbc.execute("DROP TRIGGER fail_relation");
   var clear=args("classify","clear",Map.of("ids",List.of("asset")));nativeService.execute(clear);
   var deleteModule=args("module_delete","delete-module",Map.of());deleteModule.put("systemId",systemId);deleteModule.put("id",moduleId);nativeService.execute(deleteModule);
   var delete=args("system_delete","delete-system",Map.of());delete.put("id",systemId);nativeService.execute(delete);
   assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM functional_business_system WHERE id=?",Long.class,systemId));
   ReflectionTestUtils.setField(nativeService,"writesEnabled",false);
   when(access.authorize("p","CASE_ASSET:READ+ADD")).thenThrow(AgentBusinessAccess.denied());assertThrows(Exception.class,()->nativeService.execute(create));
  } finally {AgentTokenContext.clear();}
 }
 private Map<String,Object> args(String action,String request,Map<String,Object> data){var args=new HashMap<String,Object>();args.put("sourceProjectId","p");args.put("action",action);args.put("requestId",request);args.put("confirm",true);args.put("data",data);return args;}
}
