package io.metersphere.agent.service;

import io.metersphere.agent.controller.QualityPlanController;
import io.metersphere.agent.controller.QualityPlanController.Count;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QualityPlanTests {
    @Test void partitionsActiveAssociationsAndRejectsForeignPlans() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:qualityplans;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        jdbc.execute("CREATE TABLE test_plan (id VARCHAR, project_id VARCHAR, type VARCHAR,name VARCHAR,create_time BIGINT)");
        jdbc.execute("INSERT INTO test_plan VALUES ('a','p','TEST_PLAN','name',10),('b','other','TEST_PLAN','name',11)");
        jdbc.execute("CREATE TABLE plan_functional_case_effective (functional_case_id VARCHAR,test_plan_id VARCHAR,last_exec_result VARCHAR)");
        jdbc.execute("CREATE TABLE test_plan_api_case (api_case_id VARCHAR,test_plan_id VARCHAR,last_exec_result VARCHAR)");
        jdbc.execute("CREATE TABLE test_plan_api_scenario (api_scenario_id VARCHAR,test_plan_id VARCHAR,last_exec_result VARCHAR)");
        for(String table : Set.of("functional_case","api_test_case","api_scenario")){
            jdbc.execute("CREATE TABLE " + table + "(id VARCHAR, deleted BOOLEAN)");
            jdbc.execute("INSERT INTO "+table+" VALUES ('active',false),('deleted',true)");
        }
        jdbc.execute("INSERT INTO plan_functional_case_effective VALUES ('active','a','SUCCESS'),('active','b','ERROR'),('deleted','a','ERROR')");
        jdbc.execute("INSERT INTO test_plan_api_case VALUES ('active','a','BLOCKED')");
        jdbc.execute("INSERT INTO test_plan_api_scenario VALUES ('active','a',NULL)");
        var access = mock(AgentExecutionReuseAccess.class);
        var controller = new QualityPlanController(jdbc, access);
        assertEquals(1, controller.plans("p",1).size());
        assertEquals(Set.of(new Count("FUNCTIONAL","SUCCESS",1),new Count("API_CASE","BLOCKED",1),
                new Count("API_SCENARIO",null,1)), Set.copyOf(controller.summary("p","a")));
        assertThrows(BusinessGovernanceException.class,()->controller.summary("p","b"));
        verify(access,times(3)).authorize("p",false,"PROJECT_TEST_PLAN:READ",null);
        jdbc.execute("""
            CREATE TABLE agent_quality_plan_snapshot(project_id VARCHAR,plan_id VARCHAR,actor_id VARCHAR,
                request_id VARCHAR,captured_at BIGINT,counts_json VARCHAR,PRIMARY KEY(project_id,plan_id,actor_id,request_id))
            """);
        when(access.authorize("p",true,"PROJECT_TEST_PLAN:READ+EXECUTE",null)).thenReturn("owner");
        var capture = new QualityPlanController.Capture("p","a","request0001");
        var first = controller.capture(capture);
        jdbc.update("UPDATE test_plan_api_case SET last_exec_result='SUCCESS'");
        assertEquals(first,controller.capture(capture));
        assertEquals(java.util.List.of(first),controller.history("p","a"));
        assertNotEquals(first.counts(),controller.capture(
                new QualityPlanController.Capture("p","a","request0002")).counts());
        assertEquals(2,controller.history("p","a").size());
        assertThrows(BusinessGovernanceException.class,()->controller.history("p","b"));
        when(access.authorize("p",true,"PROJECT_TEST_PLAN:READ+EXECUTE",null))
            .thenThrow(new BusinessGovernanceException("DENIED","无权限"));
        assertThrows(BusinessGovernanceException.class,()->controller.capture(capture));
    }
}
