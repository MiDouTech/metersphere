package io.metersphere.agent.service;

import io.metersphere.agent.dto.*;
import io.metersphere.sdk.exception.MSException;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TestContextServiceTests {
    private final AgentFunctionalCaseSearchService search=mock(AgentFunctionalCaseSearchService.class);
    private final AgentDirectExecutionService execution=mock(AgentDirectExecutionService.class);
    private final TestContextService service=new TestContextService(search,execution);
    private final AgentCaseSearchResponse page=new AgentCaseSearchResponse();
    private final AgentCaseDTO row=new AgentCaseDTO();
    private final Map<String,Object> args=new HashMap<>(Map.of("projectId","p","planId","t"));
    private final Map<String,Object> contract=new HashMap<>();

    @Test void emptyFocusDoesNotReadDefaultCases(){
        args.put("focus", List.of());
        assertThrows(MSException.class, () -> service.prepare(args));
        verifyNoInteractions(search, execution);
    }

    @BeforeEach void setup(){
        row.setProjectId("p"); row.setTestPlanId("t"); row.setTestPlanCaseId("r"); row.setCaseId("c");
        page.setCases(List.of(row)); page.setProjectId("p"); page.setHasMore(true);
        when(search.search(any())).thenReturn(page);
        contract.put("case",row); contract.put("policyHash","v1"); contract.put("contentHash","h");
        when(execution.contractV2(Map.of("projectId","p","planId","t","caseId","c"))).thenReturn(contract);
    }
    private Map<?,?> detail(){return (Map<?,?>)((List<?>)service.prepare(args).get("details")).getFirst();}
    @Test void refreshNeverSkipsDataOrAuthorization(){
        var first=detail();
        args.put("known",List.of(first.get("revision")));
        contract.put("preparation","fresh");
        var second=detail();
        assertFalse(second.containsKey("definition"));
        assertEquals("fresh",second.get("preparation"));
        contract.put("policyHash","v2");
        assertTrue(detail().containsKey("definition"));
        when(search.search(any())).thenThrow(new MSException("DENIED"));
        assertThrows(MSException.class,this::detail);
    }
    @Test void summaryOnly(){
        args.put("detailCount",0);
        assertEquals(true,service.prepare(args).get("hasMore"));
        verifyNoInteractions(execution);
    }
    @Test void staleAndDuplicateFocusRejected(){
        for(var focus:List.of(List.of("other"),List.of("r","r"))){
            args.put("focus",focus);
            assertThrows(MSException.class,this::detail);
        }
        verifyNoInteractions(execution);
    }
    @Test void rejectModuleFallback(){
        args.put("module","unknown"); args.put("priority",List.of("P0"));
        assertThrows(MSException.class,this::detail);
        verifyNoInteractions(execution);
    }
    @Test void rejectForeignPlanAndProject(){
        row.setTestPlanId("other");
        assertThrows(MSException.class,this::detail);
        row.setTestPlanId("t");row.setProjectId("foreign");
        assertThrows(MSException.class,this::detail);
        verifyNoInteractions(execution);
    }
    @Test void invalidBounds(){
        for(var field:List.of("detailCount","pageSize","page","unknown")){
            args.put(field,-1);
            assertThrows(MSException.class,this::detail);
            args.remove(field);
        }
        verifyNoInteractions(search);
    }
}
