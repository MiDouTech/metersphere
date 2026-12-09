package io.metersphere.agent.service;

import io.metersphere.agent.controller.AgentExecutionPackageController;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.system.domain.AgentToken;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class AgentExecutionReuseHttpTests {
    @Test void candidateCanBeSavedThenReadThroughTheActualControllerAndDatabase() throws Exception {
        var fixture=new AgentExecutionPackageServiceTests();fixture.setup();
        var mvc=MockMvcBuilders.standaloneSetup(new AgentExecutionPackageController(fixture.service)).setControllerAdvice(new io.metersphere.agent.controller.BusinessGovernanceExceptionHandler()).build();
        var json=new com.fasterxml.jackson.databind.ObjectMapper();
        var response=mvc.perform(post("/api/ai/execution-packages/candidates").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(AgentExecutionPackageServiceTests.candidate()))).andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)).andReturn();
        var created=json.readTree(response.getResponse().getContentAsString());
        mvc.perform(get("/api/ai/execution-packages/versions/"+created.path("versionId").asText()).param("projectId","p"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.manifest.engine").value("PLAYWRIGHT"));
        mvc.perform(get("/api/ai/execution-packages").param("projectId","p"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].compatibility.state").value("INCOMPATIBLE"));
        mvc.perform(post("/api/ai/execution-packages/candidates").contentType(MediaType.APPLICATION_JSON).content("{\"projectId\":\"p\",\"requestId\":\"invalid\",\"name\":\"x\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("EXECUTION_PACKAGE_VALIDATION")).andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test void packageAuthorizationUsesFreshProjectRbacRatherThanOrganizationKnowledgePermissions() {
        var access=mock(AgentBusinessAccess.class);
        when(access.project("p","AI_EXECUTION:RUN",true)).thenReturn("user");
        var service=new AgentExecutionReuseAccess(mock(org.springframework.jdbc.core.JdbcTemplate.class),access);
        var token=new AgentToken();token.setId("token");token.setUserId("user");AgentTokenContext.set(token);
        try {
            assertEquals("user",service.authorize("p",true,"AI_EXECUTION:RUN","ignored-legacy-scope"));
            verify(access).project("p","AI_EXECUTION:RUN",true);
            when(access.project("p","AI_EXECUTION:PUBLISH",true)).thenThrow(AgentBusinessAccess.denied());
            assertThrows(RuntimeException.class,()->service.authorize("p",true,"AI_EXECUTION:PUBLISH","ignored"));
        } finally {AgentTokenContext.clear();}
    }

    @Test void publicationReaderSupportsSessionBoundaryWithoutInventingAgentToken() throws Exception {
        AgentTokenContext.clear();
        var fixture=new AgentExecutionPackageServiceTests();fixture.setup();
        fixture.jdbc.execute("CREATE TABLE functional_case(id VARCHAR(64),project_id VARCHAR(64),deleted BOOLEAN)");
        fixture.jdbc.update("INSERT INTO functional_case VALUES ('case','p',FALSE)");
        fixture.jdbc.execute("CREATE TABLE agent_case_submission(id VARCHAR(64),case_id VARCHAR(64),project_id VARCHAR(64),result VARCHAR(24),gate_status VARCHAR(24),review_code VARCHAR(64),reviewer_version VARCHAR(64),content_hash VARCHAR(64),policy_hash VARCHAR(64),facts TEXT,create_time BIGINT)");
        fixture.jdbc.update("INSERT INTO agent_case_submission VALUES ('submission','case','p','SUCCESS','ACCEPTED','STRUCTURE_VALIDATED','v2','hash','policy','{}',1)");
        var service=new AgentDirectExecutionService();
        org.springframework.test.util.ReflectionTestUtils.setField(service,"jdbc",fixture.jdbc);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"reuseAccess",fixture.authorization);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"cipher",new io.metersphere.agent.security.AgentFactCipher());
        var result=service.reportForPackage(java.util.Map.of("projectId","p","caseId","case","submissionId","submission"));
        assertEquals("SUCCESS",result.get("result"));assertNull(AgentTokenContext.get());
        verify(fixture.authorization).authorize("p",false,"FUNCTIONAL_CASE:READ",io.metersphere.agent.constants.AgentTokenScope.FUNCTIONAL_READ);
        assertThrows(RuntimeException.class,()->service.reportForPackage(java.util.Map.of("projectId","p","caseId","other-case","submissionId","submission")));
    }
}
