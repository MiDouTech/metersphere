package io.metersphere.agent.service;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.agent.tool.BuiltinAgentMcpToolConfig;
import io.metersphere.sdk.constants.PermissionConstants;
import io.metersphere.sdk.exception.MSException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentInspectionTests {
    @Test void inspectionRequiresCurrentPermissions() {
        var service=new AgentProjectInspectionService();
        var projects=mock(AgentProjectService.class);
        var access=mock(AgentBusinessAccess.class);
        var jdbc=mock(JdbcTemplate.class);
        ReflectionTestUtils.setField(service,"projects",projects);
        ReflectionTestUtils.setField(service,"access",access);
        ReflectionTestUtils.setField(service,"jdbc",jdbc);
        when(projects.resolveProjectId("p")).thenReturn("p");
        when(access.project("p",PermissionConstants.PROJECT_USER_READ,false,AgentTokenScope.PROJECT_READ))
                .thenThrow(AgentBusinessAccess.denied());
        assertThrows(MSException.class,()->service.inspect("project.members.list",Map.of("projectId","p")));
        verifyNoInteractions(jdbc);
        assertThrows(MSException.class,()->service.inspect("project.version.list",Map.of("projectId","p","page",0)));
        verifyNoInteractions(jdbc);
    }

    @Test void writesRequireConfirmationBeforeDispatch() {
        var actions=new AgentPlanActions();
        for(String tool:List.of("test_plan.start","test_plan.finish","test_plan.assignee.batch","test_plan.report.generate","case_review.submit"))
            assertThrows(MSException.class,()->actions.execute(tool,Map.of("projectId","p","requestId","r")));
    }

    @Test void rejectsInvalidCatalogArguments() {
        for(var args:List.of(Map.of("projectId","p"),Map.of("assetTypes",List.of()),Map.of("assetTypes",List.of("CASE","CASE")),
                Map.of("assetTypes",List.of("UNKNOWN")),Map.of("assetTypes",List.of("CASE"),"limit",101))) {
            assertThrows(MSException.class,()->ReflectionTestUtils.invokeMethod(BuiltinAgentMcpToolConfig.class,"catalogProject",args));
        }
    }
}
