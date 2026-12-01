package io.metersphere.agent.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.metersphere.agent.service.AgentBusinessAccess;
import io.metersphere.agent.service.ExternalExecutorService;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class BusinessAssetEvidenceControllerTests {
  @Test
  void routeUsesAssetVersionBindingAndNeverCachesEvidence() throws Exception {
    var service = mock(ExternalExecutorService.class);
    when(service.businessAssetEvidence(null, "a", "v", "e"))
        .thenReturn(Map.of("contentType", "image/png", "content", "AQID"));
    var mvc = MockMvcBuilders.standaloneSetup(new BusinessAssetEvidenceController(service))
        .defaultRequest(get("/").accept(org.springframework.http.MediaType.APPLICATION_JSON))
        .setControllerAdvice(new BusinessGovernanceExceptionHandler()).build();
    mvc.perform(get("/business-assets/a/versions/v/evidence/e"))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.contentType").value("image/png"));
    verify(service).businessAssetEvidence(null, "a", "v", "e");
    when(service.businessAssetEvidence(null, "a", "v", "e"))
        .thenThrow(AgentBusinessAccess.denied());
    mvc.perform(get("/business-assets/a/versions/v/evidence/e"))
        .andExpect(status().isForbidden()).andExpect(jsonPath("$.traceId").isNotEmpty())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_ACCESSIBLE"));
  }
}
