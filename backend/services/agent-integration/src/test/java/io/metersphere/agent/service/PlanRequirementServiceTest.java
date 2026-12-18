package io.metersphere.agent.service;

import io.metersphere.agent.controller.PlanRequirementController;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.controller.handler.ResultResponseBodyAdvice;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PlanRequirementServiceTest {
    private final GlobalAssetAccess global=mock(GlobalAssetAccess.class);
    private final AgentExecutionReuseAccess access=mock(AgentExecutionReuseAccess.class);
    private final JdbcTemplate jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1"));
    private final PlanRequirementService service=new PlanRequirementService(jdbc,global,access);

    private String metadata(String until) {
        var reuse=Map.of("purpose","回归","usageInstructions","按单选择","environmentRef","test",
            "reuseConditions","手工核实","cleanupStatus","RETAINED","validUntil",until);
        return DataAssetMetadata.encode("订单样本",null,null,"JSON",null,reuse);
    }

    @BeforeEach void setup() throws Exception {
        jdbc.execute(Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_192__case_import_data_requirement.sql")));
        jdbc.execute("CREATE TABLE project AS SELECT 'p' id,'org' organization_id,1 enable,0 deleted");
        jdbc.execute("CREATE TABLE test_plan AS SELECT 'plan' id,'p' project_id,'TEST_PLAN' type");
        jdbc.execute("CREATE TABLE plan_functional_case_effective(test_plan_id VARCHAR,functional_case_id VARCHAR)");
        jdbc.execute("INSERT INTO plan_functional_case_effective VALUES ('plan','case'),('plan','case'),('plan','other')");
        jdbc.execute("CREATE TABLE functional_case(id VARCHAR, project_id VARCHAR,deleted INT,update_time BIGINT,name VARCHAR)");
        jdbc.execute("INSERT INTO functional_case VALUES('case','p',0,10,'支付'),('other','other',0,10,'其他')");
        jdbc.execute("CREATE TABLE data_asset AS SELECT 'asset' id,'org' organization_id,0 deleted,'v1' current_version_id,'订单样本' name,'JSON' format");
        jdbc.execute("CREATE TABLE data_asset_version(id VARCHAR,asset_id VARCHAR,parse_status VARCHAR,metadata_json VARCHAR)");
        jdbc.update("INSERT INTO data_asset_version VALUES('v1','asset','READY',?)",metadata("2099-01-01T00:00:00Z"));
        jdbc.execute("CREATE TABLE data_asset_source_quarantine(asset_id VARCHAR,restored INT)");
        jdbc.update("""
            INSERT INTO functional_case_data_requirement VALUES
              ('org','p','case',10,'asset','v1',3,'job',1,2,'user',1),
              ('org','p','case',9,'asset','v1',8,'earlier',1,2,'user',1)
            """);
        when(global.authorize("p","TEST_DATA_ASSET:READ")).thenReturn(new GlobalAssetAccess.Scope("org","user"));
        when(access.authorize(eq("p"),eq(false),anyString(),isNull())).thenReturn("user");
    }

    @Test void selectsCaseBeforePaginationAndRejectsUnrelatedCases() {
        for(int i=0;i<35;i++) {
            jdbc.update("INSERT INTO functional_case VALUES (?, 'p',0,10,'样例')","a"+i);
            jdbc.update("INSERT INTO plan_functional_case_effective VALUES ('plan',?)","a"+i);
        }
        assertTrue(service.list("p","plan",1).hasMore());
        var page=service.forCase("p","plan","case");
        assertFalse(page.hasMore());
        assertEquals(1,page.items().size());
        assertEquals("REUSABLE",page.items().getFirst().status());
        assertEquals("UNDECLARED",service.forCase("p","plan","a1").items().getFirst().status());
        assertThrows(BusinessGovernanceException.class,()->service.forCase("p","plan","other"));
        assertThrows(BusinessGovernanceException.class,()->service.forCase("p","missing","case"));
        assertThrows(BusinessGovernanceException.class,()->service.forCase("p","plan"," "));
    }

    private String state() {
        var items=service.list("p","plan",1).items();
        assertEquals(1,items.size());
        assertEquals("case",items.getFirst().caseId());
        return items.getFirst().status();
    }

    @Test void httpReadDeduplicatesAndOmitsForeignCase() throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(new PlanRequirementController(service))
            .setControllerAdvice(new ResultResponseBodyAdvice()).build();
        mvc.perform(get("/api/ai/quality/plans/requirements").param("projectId","p").param("planId","plan"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].quantity").value(3))
            .andExpect(jsonPath("$.data.items[0].status").value("REUSABLE"));
        mvc.perform(get("/ai/quality/plans/requirements").param("projectId","p").param("planId","other"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.traceId").isNotEmpty());
        verify(access,atLeastOnce()).authorize("p",false,"FUNCTIONAL_CASE:READ",null);
        verify(access,atLeastOnce()).authorize("p",false,"PROJECT_TEST_PLAN:READ",null);
        verify(access,atLeastOnce()).authorize("p",false,"AI_EXECUTION:READ",null);
    }

    @Test void expiredAndOldVersionsAreNotSelectable() {
        assertEquals("REUSABLE",state());
        jdbc.update("UPDATE data_asset_version SET metadata_json=?",metadata("2001-01-01T00:00:00Z"));
        assertEquals("EXPIRED",state());
        jdbc.update("UPDATE data_asset SET current_version_id='v2'");
        assertEquals("STALE_VERSION",state());
        jdbc.update("UPDATE functional_case SET update_time=11");
        assertEquals("STALE_CASE",state());
        jdbc.update("DELETE FROM functional_case_data_requirement");
        assertEquals("UNDECLARED",state());
    }

    @Test void unauthorizedDataAndProjectAreRejected() {
        jdbc.update("UPDATE data_asset SET organization_id='bad'");
        assertEquals("UNAVAILABLE",state());
        assertNull(service.list("p","plan",1).items().getFirst().assetId());
        jdbc.update("UPDATE test_plan SET project_id='x'");
        assertThrows(BusinessGovernanceException.class,()->service.list("p","plan",1));
        when(global.authorize("p","TEST_DATA_ASSET:READ")).thenThrow(AgentBusinessAccess.denied());
        assertThrows(MSException.class,()->service.list("p","plan",1));
    }

    @Test void pagedAndReadOnly() {
        for(int i=0;i<30;i++) {
            jdbc.update("INSERT INTO functional_case VALUES(?,'p',0,10,'测试')","case"+i);
            jdbc.update("INSERT INTO plan_functional_case_effective VALUES('plan',?)","case"+i);
        }
        assertTrue(service.list("p","plan",1).hasMore());
        assertEquals(1,service.list("p","plan",2).items().size());
        assertFalse(service.list("p","plan",2).hasMore());
        assertThrows(BusinessGovernanceException.class,()->service.list("p","plan",0));
    }
}
