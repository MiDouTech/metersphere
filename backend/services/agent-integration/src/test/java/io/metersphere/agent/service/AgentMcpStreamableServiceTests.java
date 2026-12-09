package io.metersphere.agent.service;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

class AgentMcpStreamableServiceTests {
    @Test
    void correlationIsReturnedOnFailureAndThreadContextIsRestored() {
        String old=org.slf4j.MDC.get("traceId");
        try {
            org.slf4j.MDC.remove("traceId");
            var failed=service.handle(Map.of("id",1,"method","tools/call","params",
                    Map.of("name","metersphere.execution.trigger.fire","arguments",Map.of())));
            var data=(Map<?,?>)((Map<?,?>)failed.get("error")).get("data");
            Assertions.assertNotNull(data.get("traceId"));
            Assertions.assertNull(org.slf4j.MDC.get("traceId"));
            org.slf4j.MDC.put("traceId","outer-trace");
            service.handle(Map.of("id",2,"method","ping"));
            Assertions.assertEquals("outer-trace",org.slf4j.MDC.get("traceId"));
        } finally {
            if(old==null)org.slf4j.MDC.remove("traceId");else org.slf4j.MDC.put("traceId",old);
        }
    }

    @Test
    void genericWriteDiscoveryContainsUsableIdempotencyKeyWithoutChangingStateProtocols() {
        var registry=org.mockito.Mockito.mock(io.metersphere.agent.tool.AgentMcpToolRegistry.class);
        var handler=org.mockito.Mockito.mock(io.metersphere.agent.tool.AgentMcpToolHandler.class);
        org.mockito.Mockito.when(handler.name()).thenReturn("metersphere.functional.case.create");
        org.mockito.Mockito.when(handler.inputSchema()).thenReturn(Map.of("type","object","properties",Map.of(),"required",java.util.List.of(),"additionalProperties",false));
        org.mockito.Mockito.when(registry.isWriteTool("metersphere.functional.case.create")).thenReturn(true);
        ReflectionTestUtils.setField(service,"agentMcpToolRegistry",registry);
        Map<?,?> schema=ReflectionTestUtils.invokeMethod(service,"schemaWithIdempotency",handler);
        Assertions.assertTrue(((Map<?,?>)schema.get("properties")).containsKey("requestId"));
        Assertions.assertTrue(((java.util.List<?>)schema.get("required")).contains("requestId"));
        var plan=new io.metersphere.agent.tool.BuiltinAgentMcpToolConfig().testPlanCreateTool(org.mockito.Mockito.mock(AgentTestPlanWriteService.class));
        var planSchema=plan.inputSchema();
        var keySchema=(Map<?,?>)((Map<?,?>)planSchema.get("properties")).get("requestId");
        Assertions.assertEquals(128,keySchema.get("maxLength"));Assertions.assertEquals("[A-Za-z0-9_.:-]{1,128}",keySchema.get("pattern"));
        Assertions.assertTrue(((java.util.List<?>)planSchema.get("required")).contains("requestId"));
        org.mockito.Mockito.when(handler.name()).thenReturn("metersphere.functional.attachment.upload.prepare");
        org.mockito.Mockito.when(registry.isWriteTool(handler.name())).thenReturn(true);
        Assertions.assertEquals(handler.inputSchema(),ReflectionTestUtils.invokeMethod(service,"schemaWithIdempotency",handler));
    }

    @Test
    void malformedIdempotencyKeyReturnsValidationError() {
        var response=service.handle(Map.of("jsonrpc","2.0","id",88,"method","tools/call",
                "params",Map.of("name","metersphere.test_plan.create","arguments",Map.of("requestId",42))));
        var data=(Map<?,?>)((Map<?,?>)response.get("error")).get("data");
        Assertions.assertEquals("AGENT_VALIDATION_ERROR",data.get("code"));
    }

    private AgentMcpStreamableService service;

    @Test void runtimeCacheCannotReplayAfterCurrentRoleIsRevoked() {
        var guard=org.mockito.Mockito.mock(AgentRuntimeRoleAccess.class);
        var cache=org.mockito.Mockito.mock(AgentIdempotencyService.class);
        var handler=org.mockito.Mockito.mock(io.metersphere.agent.tool.AgentMcpToolHandler.class);
        org.mockito.Mockito.when(handler.name()).thenReturn("metersphere.execution.cancel");
        org.mockito.Mockito.when(handler.requiredScope()).thenReturn("AI_EXECUTION_CANCEL");
        org.mockito.Mockito.when(handler.execute(org.mockito.ArgumentMatchers.anyMap())).thenReturn(Map.of("cancelled",true));
        var registry=new io.metersphere.agent.tool.AgentMcpToolRegistry(java.util.List.of(handler));
        var rate=org.mockito.Mockito.mock(io.metersphere.agent.security.AgentTokenRateLimiter.class);
        org.mockito.Mockito.when(rate.tryAcquireTool(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        ReflectionTestUtils.setField(service,"runtimeRoleAccess",guard);
        ReflectionTestUtils.setField(service,"agentIdempotencyService",cache);
        ReflectionTestUtils.setField(service,"agentMcpToolRegistry",registry);
        ReflectionTestUtils.setField(service,"agentTokenRateLimiter",rate);
        var token=new io.metersphere.system.domain.AgentToken();token.setId("token");token.setUserId("user");
        io.metersphere.agent.security.AgentTokenContext.set(token);
        var args=Map.<String,Object>of("executionTaskId","task","requestId","same-request");
        org.mockito.Mockito.when(cache.findCachedResponse(handler.name(),"same-request",args)).thenReturn(java.util.Optional.of(Map.of("cached",true)));
        var request=Map.<String,Object>of("id",1,"method","tools/call","params",Map.of("name",handler.name(),"arguments",args));
        try {
            Assertions.assertNull(service.handle(request).get("error"));
            org.mockito.Mockito.clearInvocations(cache);
            org.mockito.Mockito.doThrow(AgentBusinessAccess.denied()).when(guard).authorize(handler,args);
            Assertions.assertNotNull(service.handle(request).get("error"));
            org.mockito.Mockito.verifyNoInteractions(cache);
            org.mockito.Mockito.verify(guard,org.mockito.Mockito.times(2)).authorize(handler,args);
        } finally {io.metersphere.agent.security.AgentTokenContext.clear();}
    }

    @BeforeEach
    void setUp() {
        // isNotification / handleNotification 不依赖注入字段
        service = new AgentMcpStreamableService();
        org.springframework.test.util.ReflectionTestUtils.setField(service, "runtimeRoleAccess", org.mockito.Mockito.mock(io.metersphere.agent.service.AgentRuntimeRoleAccess.class));
        ReflectionTestUtils.setField(service, "safeErrorMapper", new AgentSafeErrorMapper());
    }

    @Test
    void directTriggerToolCallIsAlwaysForbiddenForPersonalMcp() {
        Map<String, Object> request = new HashMap<>();
        request.put("jsonrpc", "2.0");
        request.put("id", 7);
        request.put("method", "tools/call");
        request.put("params", Map.of("name", "metersphere.execution.trigger.fire", "arguments", Map.of()));
        Map<String, Object> response = service.handle(request);
        Map<?, ?> error = (Map<?, ?>) response.get("error");
        Map<?, ?> data = (Map<?, ?>) error.get("data");
        Assertions.assertEquals("MCP_TOOL_FORBIDDEN", data.get("code"));
    }

    @Test
    void notificationWithoutIdShouldBeDetected() {
        Map<String, Object> request = new HashMap<>();
        request.put("jsonrpc", "2.0");
        request.put("method", "notifications/initialized");
        Assertions.assertTrue(service.isNotification(request));
    }

    @Test
    void requestWithIdShouldNotBeNotification() {
        Map<String, Object> request = new HashMap<>();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "notifications/initialized");
        Assertions.assertFalse(service.isNotification(request));
    }

    @Test
    void handleNotificationInitializedShouldNoop() {
        Map<String, Object> request = new HashMap<>();
        request.put("jsonrpc", "2.0");
        request.put("method", "notifications/initialized");
        Assertions.assertDoesNotThrow(() -> service.handleNotification(request));
    }

    @Test
    void leaseResponseIsNeverStoredOrReplayedByGenericCache() {
        var token = new io.metersphere.system.domain.AgentToken();
        token.setId("test-token"); token.setScopes("AGENT_ALL");
        io.metersphere.agent.security.AgentTokenContext.set(token);
        try {
            var limiter = org.mockito.Mockito.mock(io.metersphere.agent.security.AgentTokenRateLimiter.class);
            org.mockito.Mockito.when(limiter.tryAcquireTool(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
            var cache = org.mockito.Mockito.mock(AgentIdempotencyService.class);
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            var handler = new io.metersphere.agent.tool.AgentMcpToolHandler() {
                public String name() { return "metersphere.task.claim"; }
                public String requiredScope() { return "TASK_CLAIM"; }
                public Map<String,Object> inputSchema() { return Map.of(); }
                public Map<String,Object> annotations() { return Map.of("readOnlyHint",false); }
                public Object execute(Map<String,Object> args) { return Map.of("leaseToken","fixture-"+calls.incrementAndGet()); }
            };
            ReflectionTestUtils.setField(service,"agentTokenRateLimiter",limiter);
            ReflectionTestUtils.setField(service,"agentIdempotencyService",cache);
            ReflectionTestUtils.setField(service,"agentMcpToolRegistry",new io.metersphere.agent.tool.AgentMcpToolRegistry(java.util.List.of(handler)));
            var request=Map.<String,Object>of("id",1,"method","tools/call","params",Map.of("name",handler.name(),"arguments",Map.of("requestId","claim-key")));
            Assertions.assertTrue(service.handle(request).containsKey("result"));
            Assertions.assertTrue(service.handle(request).containsKey("result"));
            Assertions.assertEquals(2,calls.get());
            org.mockito.Mockito.verifyNoInteractions(cache);
        } finally { io.metersphere.agent.security.AgentTokenContext.clear(); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"metersphere.business_asset.manage","metersphere.test_asset.governance","metersphere.case_asset.manage","metersphere.functional.attachment.upload.complete","metersphere.functional.import.commit","metersphere.functional.archive.prepare","metersphere.functional.snapshot.create","metersphere.functional.case.delete_preview","metersphere.execution_package.candidate_save","metersphere.execution_progress.claim","metersphere.execution_progress.save","metersphere.functional.execution.submit_v2"})
    void durableResourceProtocolsReachCurrentAuthorizationWithoutGenericRequestKey(String name) {
        var token=new io.metersphere.system.domain.AgentToken();token.setId("test-token");token.setScopes("CASE_ATTACHMENT");
        io.metersphere.agent.security.AgentTokenContext.set(token);
        try {
            var limiter=org.mockito.Mockito.mock(io.metersphere.agent.security.AgentTokenRateLimiter.class);
            org.mockito.Mockito.when(limiter.tryAcquireTool(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
            var cache=org.mockito.Mockito.mock(AgentIdempotencyService.class);
            var calls=new java.util.concurrent.atomic.AtomicInteger();
            var roleAllowed=new java.util.concurrent.atomic.AtomicBoolean(true);
            var handler=new io.metersphere.agent.tool.AgentMcpToolHandler() {
                public String name(){return name;}
                public String requiredScope(){return "CASE_ATTACHMENT";}
                public Map<String,Object> inputSchema(){return Map.of();}
                public Map<String,Object> annotations(){return Map.of("readOnlyHint",false);}
                public Object execute(Map<String,Object> args){
                    if(!roleAllowed.get())throw new io.metersphere.sdk.exception.MSException("AGENT_RESOURCE_NOT_ACCESSIBLE");
                    return Map.of("checked",calls.incrementAndGet());
                }
            };
            ReflectionTestUtils.setField(service,"agentTokenRateLimiter",limiter);
            ReflectionTestUtils.setField(service,"agentIdempotencyService",cache);
            ReflectionTestUtils.setField(service,"agentMcpToolRegistry",new io.metersphere.agent.tool.AgentMcpToolRegistry(java.util.List.of(handler)));
            var request=Map.<String,Object>of("id",1,"method","tools/call","params",Map.of("name",name,"arguments",Map.of("uploadId","resource")));
            Assertions.assertTrue(service.handle(request).containsKey("result"));
            Assertions.assertTrue(service.handle(request).containsKey("result"));
            token.setScopes("FUNCTIONAL_READ");
            Assertions.assertTrue(service.handle(request).containsKey("result"));
            roleAllowed.set(false);
            Assertions.assertTrue(service.handle(request).containsKey("error"));
            Assertions.assertEquals(3,calls.get());org.mockito.Mockito.verifyNoInteractions(cache);
        } finally {io.metersphere.agent.security.AgentTokenContext.clear();}
    }
}
