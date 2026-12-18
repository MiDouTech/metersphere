package io.metersphere.agent.service;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.system.domain.AgentToken;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class QualityIdentityTests {
    @Test
    void permissionDiscoveryOnlyIdentifiesActiveCaller() {
        var service = new AgentProjectInspectionService();
        var projects = Mockito.mock(AgentProjectService.class);
        var access = Mockito.mock(AgentBusinessAccess.class);
        ReflectionTestUtils.setField(service, "access", access);
        ReflectionTestUtils.setField(service, "projects", projects);
        Mockito.when(projects.resolveProjectId("project")).thenReturn("project");
        var token = new AgentToken();
        token.setUserId("caller");
        Mockito.when(access.activeToken(AgentTokenScope.PROJECT_READ)).thenReturn(token);
        var result = (Map<?, ?>) service.inspect("project.permissions.get",
                Map.of("projectId", "project", "userId", "somebody-else"));
        assertEquals("caller", result.get("userId"));
        assertEquals("project", result.get("projectId"));
        assertFalse(((Map<?, ?>) result.get("permissions")).containsValue(true));
        assertEquals(java.util.Set.of("userId", "projectId", "permissions"), result.keySet());
    }
}
