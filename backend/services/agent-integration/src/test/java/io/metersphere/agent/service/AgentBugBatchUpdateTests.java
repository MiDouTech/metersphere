package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentBugUpdateRequest;
import io.metersphere.sdk.exception.MSException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AgentBugBatchUpdateTests {
    private final AgentOperationExecutor operations=mock(AgentOperationExecutor.class);
    private final AgentBusinessAccess access=mock(AgentBusinessAccess.class);
    private final AgentProjectService projects=mock(AgentProjectService.class);
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final AgentGenericMcpWriteService service=new AgentGenericMcpWriteService(operations,access,projects,jdbc);
    private Map<String,Object> item(String id) { return new LinkedHashMap<>(Map.of("projectId","p","bugId",id,"expectedResolveTime",1796659200000L)); }
    private void prepare() {
        when(projects.resolveProjectId("p")).thenReturn("p");
        when(jdbc.queryForObject(anyString(),eq(Long.class),any(),any())).thenReturn(1L);
        when(operations.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{ ((Runnable)inv.getArgument(4)).run();return ((Supplier<?>)inv.getArgument(5)).get(); });
        when(operations.executeWithLegacyArguments(anyString(),anyString(),any(),eq(Map.class),any(),any(),any())).thenAnswer(inv->{ ((Runnable)inv.getArgument(4)).run();return ((Supplier<?>)inv.getArgument(5)).get(); });
    }
    @Test void batchRunsThroughOwnedProtocolAndReturnsResults() {
        prepare();var keys=new ArrayList<String>();
        var result=service.executeBugBatch(Map.of("requestId","batch","updates",List.of(item("a"),item("b"))),args->{keys.add((String)args.get("requestId"));return Map.of("ok",true);});
        assertEquals("SUCCEEDED",result.get("status"));assertEquals(2,keys.size());assertNotEquals(keys.get(0),keys.get(1));
        verify(operations).execute(eq("bug.batch.identity"),eq("batch"),any(),eq(Map.class),any(),any());
    }
    @Test void failureReturnsEarlierSuccessAndUnexecutedItems() {
        prepare();var called=new ArrayList<String>();
        var result=service.executeBugBatch(Map.of("requestId","batch","updates",List.of(item("a"),item("b"),item("c"))),args->{called.add((String)args.get("bugId"));if(args.get("bugId").equals("b"))throw new MSException("VERSION_CONFLICT");return Map.of("ok",true);});
        var items=(List<Map<String,Object>>)result.get("items");
        assertEquals(List.of("a","b"),called);assertEquals(List.of("SUCCEEDED","FAILED","NOT_EXECUTED"),items.stream().map(i->i.get("status")).toList());
        assertTrue(items.get(1).containsKey("error"));
    }
    @Test void rejectsDuplicateAndOversizedBatchesBeforeWriting() {
        prepare();assertThrows(MSException.class,()->service.executeBugBatch(Map.of("requestId","b","updates",List.of(item("a"),item("a"))),x->Map.of()));
        assertThrows(MSException.class,()->service.executeBugBatch(Map.of("requestId","b","updates",Collections.nCopies(101,item("a"))),x->Map.of()));verifyNoInteractions(operations);
    }
    @Test void unauthorizedBatchNeverCallsWriter() {
        prepare();doThrow(new MSException("PERMISSION_DENIED")).when(access).project(anyString(),anyString(),eq(true),anyString());
        assertThrows(MSException.class,()->service.executeBugBatch(Map.of("requestId","b","updates",List.of(item("a"))),x->{fail("must not write");return Map.of();}));
    }
    @Test void validatesDateWithoutCoercingStringsOrFractions() {
        for(Object bad:List.of(-1,1.5,"1796659200000",253402272000000L))assertThrows(MSException.class,()->AgentBugUpdateRequest.validateExpectedResolveTime(Map.of("expectedResolveTime",bad)));
        AgentBugUpdateRequest.validateExpectedResolveTime(Map.of());
        var clear=new HashMap<String,Object>();clear.put("expectedResolveTime",null);AgentBugUpdateRequest.validateExpectedResolveTime(clear);
        AgentBugUpdateRequest.validateExpectedResolveTime(Map.of("expectedResolveTime",0));
    }
    @Test void nativeDispatcherUsesBatchProtocolInsteadOfRejectingWriter() {
        var stream=new AgentMcpStreamableService();
        var batch=mock(io.metersphere.agent.tool.AgentMcpToolHandler.class);
        when(batch.name()).thenReturn("metersphere.bug.batch_update");when(batch.requiredScope()).thenReturn("BUG_WRITE");
        when(batch.annotations()).thenReturn(Map.of("readOnlyHint",false));
        var registry=new io.metersphere.agent.tool.AgentMcpToolRegistry(List.of(batch));
        var limiter=mock(io.metersphere.agent.security.AgentTokenRateLimiter.class);when(limiter.tryAcquireTool(anyString(),anyString())).thenReturn(true);
        var writes=mock(AgentGenericMcpWriteService.class);
        when(writes.executeBugBatch(anyMap(),any())).thenReturn(Map.of("status","SUCCEEDED"));
        org.springframework.test.util.ReflectionTestUtils.setField(stream,"agentMcpToolRegistry",registry);
        org.springframework.test.util.ReflectionTestUtils.setField(stream,"agentTokenRateLimiter",limiter);
        org.springframework.test.util.ReflectionTestUtils.setField(stream,"genericWrites",writes);
        org.springframework.test.util.ReflectionTestUtils.setField(stream,"runtimeRoleAccess",mock(AgentRuntimeRoleAccess.class));
        org.springframework.test.util.ReflectionTestUtils.setField(stream,"safeErrorMapper",new AgentSafeErrorMapper());
        var token=new io.metersphere.system.domain.AgentToken();token.setId("t");
        io.metersphere.agent.security.AgentTokenContext.set(token);
        try {
            var response=stream.handle(Map.of("jsonrpc","2.0","id",1,"method","tools/call","params",Map.of("name",batch.name(),"arguments",Map.of("requestId","batch","updates",List.of(item("a"))))));
            assertFalse(response.containsKey("error"),response.toString());verify(writes).executeBugBatch(anyMap(),any());
        } finally {io.metersphere.agent.security.AgentTokenContext.clear();}
    }
    @Test void jacksonRejectsCoercionAndPreservesExplicitNull() throws Exception {
        var json=new com.fasterxml.jackson.databind.ObjectMapper();
        assertThrows(Exception.class,()->json.readValue("{\"expectedResolveTime\":1.5}",AgentBugUpdateRequest.class));
        assertThrows(Exception.class,()->json.readValue("{\"expectedResolveTime\":\"123\"}",AgentBugUpdateRequest.class));
        var clear=json.readValue("{\"expectedResolveTime\":null}",AgentBugUpdateRequest.class);
        assertTrue(clear.isExpectedResolveTimePresent());assertNull(clear.getExpectedResolveTime());
        var nativeClear=io.metersphere.sdk.util.JSON.parseObject("{\"expectedResolveTime\":null}",AgentBugUpdateRequest.class);
        assertTrue(nativeClear.isExpectedResolveTimePresent());
    }
    @Test void distinguishesOmissionAndExplicitClearAndMapsReadback() throws Exception {
        var request=new AgentBugUpdateRequest();assertFalse(request.isExpectedResolveTimePresent());request.setExpectedResolveTime(null);assertTrue(request.isExpectedResolveTimePresent());
        var detail=new io.metersphere.bug.dto.response.BugDetailDTO();detail.setExpectedResolveTime(1796659200000L);
        var method=AgentBugWriteService.class.getDeclaredMethod("toDetailDto",detail.getClass());method.setAccessible(true);
        var result=(io.metersphere.agent.dto.AgentBugDTO)method.invoke(new AgentBugWriteService(),detail);assertEquals(1796659200000L,result.getExpectedResolveTime());
    }
}
