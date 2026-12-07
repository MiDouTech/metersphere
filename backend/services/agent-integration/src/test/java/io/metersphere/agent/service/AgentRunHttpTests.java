package io.metersphere.agent.service;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.metersphere.agent.controller.*;
import io.metersphere.agent.tool.AgentRunLifecycleTools;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Actual controller, native handler and transactional storage; external identity is a fixture. */
class AgentRunHttpTests extends AgentRunLifecycleTests {
  @Test
  void httpAndNativeToolShareVersionedPersistentOutcome() throws Exception {
    var mvc =
        MockMvcBuilders.standaloneSetup(new AgentRunLifecycleController(service))
            .defaultRequest(get("/").accept(MediaType.APPLICATION_JSON))
            .setControllerAdvice(new BusinessGovernanceExceptionHandler(),new io.metersphere.system.controller.handler.ResultResponseBodyAdvice())
            .build();
    mvc.perform(
            post("/execution-runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"action\":\"START\",\"projectId\":\"p\",\"executorId\":\"e\",\"requestId\":\"start\",\"title\":\"云店测试\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.phase").value("PREPARING"))
        .andExpect(jsonPath("$.data.revision").value(1));
    var tool = new AgentRunLifecycleTools().executorRunManage(service);
    tool.execute(
        Map.of(
            "action",
            "UPDATE",
            "projectId",
            "p",
            "sessionId",
            "s",
            "requestId",
            "scope",
            "data",
            Map.of("expectedRevision", 1, "phase", "EXECUTING", "scope", List.of("one"))));
    String ending =
        "{\"action\":\"FINISH\",\"projectId\":\"p\",\"sessionId\":\"s\",\"requestId\":\"end\",\"data\":{\"expectedRevision\":1,\"outcome\":\"SUCCESS\",\"results\":[{\"key\":\"one\",\"result\":\"PASS\",\"actual\":\"授权成功\"}],\"retention\":\"保留\"}}";
    mvc.perform(post("/execution-runs").contentType(MediaType.APPLICATION_JSON).content(ending))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.data.code").value("RUN_VERSION_CONFLICT"))
        .andExpect(jsonPath("$.data.traceId").isNotEmpty());
    mvc.perform(
            post("/execution-runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(ending.replace("\"expectedRevision\":1", "\"expectedRevision\":2")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.phase").value("TERMINAL"));
    mvc.perform(get("/execution-runs/s").param("projectId", "p"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.outcome").value("SUCCESS"));
  }
}
