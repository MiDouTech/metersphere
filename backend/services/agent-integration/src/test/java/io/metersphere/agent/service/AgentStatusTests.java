package io.metersphere.agent.service;

import io.metersphere.sdk.exception.MSException;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AgentStatusTests {
    @Test void aggregation() {
        assertEquals("SKIP",AgentDirectExecutionService.aggregate(Set.of("SKIP")));
        assertEquals("SUCCESS",AgentDirectExecutionService.aggregate(Set.of("SKIP","SUCCESS")));
        assertEquals("BLOCKED",AgentDirectExecutionService.aggregate(Set.of("BLOCKED","SUCCESS","SKIP")));
        assertEquals("ERROR",AgentDirectExecutionService.aggregate(Set.of("ERROR","BLOCKED")));
    }

    @Test void validateScope() {
        Map<String,Object> one=Map.of("caseId","c");
        Map<String,Object> linked=Map.of("caseId","c","testPlanId","p","testPlanCaseId","r");
        assertEquals("r",AgentStatusService.targets("update",linked).getFirst().relation());
        assertThrows(MSException.class,()->AgentStatusService.targets("update",Map.of("caseId","c","testPlanId","p")));
        assertThrows(MSException.class,()->AgentStatusService.targets("preview",Map.of("targets",List.of(one,linked))));
        assertThrows(MSException.class,()->AgentStatusService.targets("batch_update",Map.of("targets",List.of(one,one))));
        assertEquals("PENDING",AgentStatusService.normalize(null));
        assertEquals("PENDING",AgentStatusService.normalize("UN_EXECUTED"));
    }
}
