package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentCaseDTO;
import io.metersphere.agent.dto.AgentCaseStepDTO;
import io.metersphere.agent.quality.GlobalQualityGate;
import io.metersphere.agent.quality.QualityPolicyValidator;
import io.metersphere.agent.security.AgentFactCipher;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.functional.service.FunctionalCaseEvidenceStore;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.domain.AgentToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named="status.mysql",matches="true")
class AgentStatusMySqlTests {
    @Test void transitionsAndReplay() throws Exception {
        var ds=new SingleConnectionDataSource("jdbc:mysql://127.0.0.1:"+Integer.parseInt(System.getenv("MS_STATUS_TEST_PORT"))+"/status_verify?useSSL=false&allowPublicKeyRetrieval=true",
                "root",Objects.requireNonNull(System.getenv("MS_STATUS_TEST_PASSWORD")),true);
        try {
            var jdbc=new JdbcTemplate(ds);
            jdbc.execute("SET NAMES utf8mb4 COLLATE utf8mb4_general_ci");
            jdbc.execute("CREATE TEMPORARY TABLE agent_idempotency_record(id VARCHAR(64) PRIMARY KEY,token_id VARCHAR(64),tool_name VARCHAR(128),request_id VARCHAR(128),request_hash CHAR(64),response_json MEDIUMTEXT,create_time BIGINT,status VARCHAR(32),hash_version VARCHAR(32),identity_version VARCHAR(32),completed_time BIGINT,UNIQUE KEY(token_id,tool_name,request_id))");
            jdbc.execute("CREATE TABLE functional_case(id VARCHAR(64) PRIMARY KEY, project_id VARCHAR(64), deleted INT, latest INT,last_execute_result VARCHAR(32),last_execute_time BIGINT,last_execute_user VARCHAR(64),update_time BIGINT)");
            jdbc.execute("CREATE TABLE test_plan(id VARCHAR(64) PRIMARY KEY,status VARCHAR(32),project_id VARCHAR(64),type VARCHAR(32))");
            jdbc.execute("CREATE TABLE test_plan_functional_case(id VARCHAR(64) PRIMARY KEY,test_plan_id VARCHAR(64),functional_case_id VARCHAR(64),last_exec_result VARCHAR(32),last_exec_time BIGINT,execute_user VARCHAR(64),create_time BIGINT,create_user VARCHAR(64),pos BIGINT,test_plan_collection_id VARCHAR(64))");
            for(String migration:List.of("131__case_scoped_execution_evidence","176__manual_status_history")){
                try(var stream=getClass().getResourceAsStream("/migration/3.7.2/ddl/V3.7.2_"+migration+".sql")) {
                    String sql=new String(Objects.requireNonNull(stream).readAllBytes(),StandardCharsets.UTF_8);
                    if(migration.startsWith("131")) jdbc.execute(sql.substring(sql.lastIndexOf("CREATE TABLE")));
                    else for(String statement:sql.split(";")) if(!statement.isBlank()) jdbc.execute(statement);
                }
            }
            jdbc.execute("INSERT INTO functional_case VALUES ('c','p',0,1,NULL,NULL,NULL,1),('d','p',0,1,NULL,NULL,NULL,1)");
            jdbc.execute("INSERT INTO test_plan VALUES ('plan','NOT_ARCHIVED','p','TEST_PLAN')");
            jdbc.execute("INSERT INTO test_plan_functional_case VALUES ('r','plan','c',NULL,NULL,'assigned',1,'u',0,'collection')");
            var token=new AgentToken();token.setId("t");token.setUserId("u");AgentTokenContext.set(token);
            var service=new AgentStatusService();
            ReflectionTestUtils.setField(service,"jdbc",jdbc);
            ReflectionTestUtils.setField(service,"operations",new AgentOperationExecutor(jdbc,new DataSourceTransactionManager(ds)));
            jdbc.execute("CREATE TABLE agent_token(id VARCHAR(64),user_id VARCHAR(64),enable TINYINT(1),project_ids VARCHAR(100))");
            jdbc.execute("INSERT INTO agent_token VALUES ('t','u',1,NULL)");
            jdbc.execute("CREATE TABLE project(id VARCHAR(64),organization_id VARCHAR(64),enable INT,deleted INT)");
            jdbc.execute("INSERT INTO project VALUES ('p','org',1,0)");
            jdbc.execute("CREATE TABLE user(id VARCHAR(64),enable INT,deleted INT,name VARCHAR(64))");
            jdbc.execute("INSERT INTO user VALUES ('u',1,0,'tester')");
            jdbc.execute("CREATE TABLE user_role_relation(user_id VARCHAR(64),role_id VARCHAR(64),source_id VARCHAR(64))");
            jdbc.execute("INSERT INTO user_role_relation VALUES ('u','tester','p')");
            jdbc.execute("CREATE TABLE user_role(id VARCHAR(64),enabled INT,type VARCHAR(32))");
            jdbc.execute("INSERT INTO user_role VALUES ('tester',1,'PROJECT')");
            jdbc.execute("CREATE TABLE user_role_permission(role_id VARCHAR(64),permission_id VARCHAR(100))");
            jdbc.execute("INSERT INTO user_role_permission VALUES ('tester','FUNCTIONAL_CASE:READ'),('tester','PROJECT_TEST_PLAN:READ')");
            ReflectionTestUtils.setField(service,"access",new AgentBusinessAccess(jdbc));
            ReflectionTestUtils.setField(service,"plans",mock(AgentMcpMaintenanceService.class));
            ReflectionTestUtils.setField(service,"execution",mock(AgentDirectExecutionService.class));
            assertThrows(MSException.class,()->prepare(service,List.of(Map.of("caseId","c")),"BLOCKED"));
            jdbc.execute("INSERT INTO user_role_permission VALUES ('tester','FUNCTIONAL_CASE:READ+UPDATE')");
            assertThrows(MSException.class,()->prepare(service,List.of(Map.of("caseId","c")),"BLOCKED"));
            jdbc.execute("INSERT INTO user_role_permission VALUES ('tester','PROJECT_TEST_PLAN:READ+EXECUTE')");
            jdbc.update("UPDATE agent_token SET project_ids=?", "[\"another\"]");
            assertThrows(MSException.class,()->prepare(service,List.of(Map.of("caseId","c")),"BLOCKED"));
            jdbc.update("UPDATE agent_token SET project_ids=?", "[\"p\"]");
            assertThrows(MSException.class,()->prepare(service,List.of(Map.of("caseId","d","testPlanId","plan","testPlanCaseId","r")),"BLOCKED"));
            for(boolean plan:List.of(false,true)) {
                Map<String,Object> target=plan?Map.of("caseId","c","testPlanId","plan","testPlanCaseId","r"):Map.of("caseId","c");
                for(String before:AgentStatusService.STATUSES) for(String after:AgentStatusService.STATUSES){
                    jdbc.update("DELETE FROM agent_manual_status_current");
                    jdbc.update("UPDATE functional_case SET last_execute_result=? WHERE id='c'",before);
                    jdbc.update("UPDATE test_plan_functional_case SET last_exec_result=?",before);
                    var args=prepare(service,List.of(target),after);
                    args.remove("targets");
                    args.putAll(target);
                    var reply=(Map<?,?>)service.run("update",args);
                    assertEquals(reply.get("operationId"),((Map<?,?>)service.run("update",args)).get("operationId"));
                    assertEquals(plan?before:after,jdbc.queryForObject("SELECT last_execute_result FROM functional_case WHERE id='c'",String.class));
                    assertEquals(after,jdbc.queryForObject("SELECT last_exec_result FROM plan_functional_case_effective",String.class));
                }
            }
            assertEquals("assigned",jdbc.queryForObject("SELECT execute_user FROM plan_functional_case_effective",String.class));
            assertEquals(60,jdbc.queryForObject("SELECT COUNT(*) FROM agent_manual_status_history",Integer.class));
            var batch=prepare(service,List.of(Map.of("caseId","c"),Map.of("caseId","d")),"BLOCKED");
            jdbc.execute("UPDATE functional_case SET last_execute_result='SUCCESS' WHERE id='d'");
            assertThrows(MSException.class,()->service.run("batch_update",batch));
            assertEquals("SKIP",jdbc.queryForObject("SELECT last_execute_result FROM functional_case WHERE id='c'",String.class));
            var fresh=prepare(service,List.of(Map.of("caseId","c"),Map.of("caseId","d")),"BLOCKED");
            jdbc.execute("CREATE TRIGGER fail_status BEFORE UPDATE ON functional_case FOR EACH ROW BEGIN IF NEW.id='d' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='simulated failure'; END IF; END");
            assertThrows(org.springframework.dao.DataAccessException.class,()->service.run("batch_update",fresh));
            assertEquals("SKIP",jdbc.queryForObject("SELECT last_execute_result FROM functional_case WHERE id='c'",String.class));
            assertEquals(60,jdbc.queryForObject("SELECT COUNT(*) FROM agent_manual_status_history",Integer.class));
            jdbc.execute("DROP TRIGGER fail_status");
            service.run("batch_update",fresh);
            assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM functional_case WHERE last_execute_result='BLOCKED'",Integer.class));
            assertEquals("MANUAL_ADJUSTMENT",jdbc.queryForObject("SELECT status_source FROM plan_functional_case_effective",String.class));
            var detail=new io.metersphere.plan.dto.response.TestPlanCaseDetailResponse();
            var views=new io.metersphere.plan.service.PlanCaseEffectiveViewService(jdbc,List.of());
            assertTrue(views.applyAdjustment("r",detail));
            assertEquals("BLOCKED",detail.getLastExecuteResult());
            assertEquals("tester",detail.getLastExecuteUserName());
            assertNull(detail.getExecutionFacts());
            jdbc.execute("UPDATE functional_case SET last_execute_result='SUCCESS',last_execute_time=last_execute_time+1 WHERE id='c'");
            assertFalse(views.applyAdjustment("r",detail));
            assertEquals("SUCCESS",jdbc.queryForObject("SELECT last_exec_result FROM plan_functional_case_effective",String.class));
            assertNull(jdbc.queryForObject("SELECT status_source FROM plan_functional_case_effective",String.class));
            assertFalse(((List<?>)service.run("history",Map.of("projectId","p","caseId","c"))).isEmpty());
            verifyMcp(service,jdbc);
            jdbc.execute("UPDATE test_plan SET status='ARCHIVED'");
            assertThrows(MSException.class,()->prepare(service,List.of(Map.of("caseId","c","testPlanId","plan","testPlanCaseId","r")),"BLOCKED"));
        } finally { AgentTokenContext.clear();ds.destroy(); }
    }

    private void verifyMcp(AgentStatusService service,JdbcTemplate jdbc) {
        var bean=new io.metersphere.agent.tool.functional.AgentStatusTools();
        List<io.metersphere.agent.tool.AgentMcpToolHandler> handlers=new ArrayList<>();
        for (String method:List.of("statusPreview","statusUpdate","statusBatchUpdate","statusHistory"))
            handlers.add(ReflectionTestUtils.invokeMethod(bean,method,service));
        var mcp=new AgentMcpStreamableService();
        var limiter=mock(io.metersphere.agent.security.AgentTokenRateLimiter.class);
        when(limiter.tryAcquireTool(anyString(),anyString())).thenReturn(true);
        ReflectionTestUtils.setField(mcp,"agentTokenRateLimiter",limiter);
        ReflectionTestUtils.setField(mcp,"agentMcpToolRegistry",new io.metersphere.agent.tool.AgentMcpToolRegistry(handlers));
        ReflectionTestUtils.setField(mcp,"safeErrorMapper",new AgentSafeErrorMapper());
        ReflectionTestUtils.setField(mcp,"runtimeRoleAccess",new AgentRuntimeRoleAccess(jdbc,new AgentBusinessAccess(jdbc),null));
        var list=mcp.handle(Map.of("jsonrpc","2.0","method","tools/list","id",1));
        assertEquals(4,((List<?>)((Map<?,?>)list.get("result")).get("tools")).size());
        var preview=rpc(mcp,"preview",Map.of("projectId","p","targets",List.of(Map.of("caseId","c")),"status","BLOCKED"));
        var args=Map.<String,Object>of("caseId","c","projectId","p","status","BLOCKED","requestId","manual-mcp",
                "expectedStatusVersion",((Map<?,?>)preview).get("statusVersion"),"confirm",true,"reason","maintenance");
        assertEquals("BLOCKED",((Map<?,?>)rpc(mcp,"update",args)).get("status"));
        assertEquals("BLOCKED",jdbc.queryForObject("SELECT last_execute_result FROM functional_case WHERE id='c'",String.class));
        assertFalse(((List<?>)rpc(mcp,"history",Map.of("caseId","c","projectId","p"))).isEmpty());
        jdbc.execute("UPDATE agent_token SET enable=0");
        var rejected=mcp.handle(Map.of("jsonrpc","2.0","id",3,"method","tools/call","params",Map.of(
                "name","metersphere.functional.case.status.update","arguments",args)));
        assertTrue(rejected.containsKey("error"));
        jdbc.execute("UPDATE agent_token SET enable=1");
    }

    private Object rpc(AgentMcpStreamableService mcp,String name,Map<String,Object> args) {
        var response=mcp.handle(Map.of("jsonrpc","2.0","id",2,"method","tools/call","params",Map.of(
                "name","metersphere.functional.case.status."+name,"arguments",args)));
        assertFalse(response.containsKey("error"),()->String.valueOf(response.get("error")));
        var result=(Map<?,?>)response.get("result");
        return ((Map<?,?>)result.get("structuredContent")).get("result");
    }

    private Map<String,Object> prepare(AgentStatusService service,List<?> targets,String status){
        Map<String,Object> args=new HashMap<>(Map.of("projectId","p","targets",targets,"status",status));
        var preview=(Map<?,?>)service.run("preview",args);
        args.put("expectedStatusVersion",preview.get("statusVersion"));
        args.put("requestId",UUID.randomUUID().toString());
        args.put("confirm",true);
        args.put("reason","integration test");
        return args;
    }
}
