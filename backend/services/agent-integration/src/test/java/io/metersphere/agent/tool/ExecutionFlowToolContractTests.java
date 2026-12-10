package io.metersphere.agent.tool;

import io.metersphere.agent.tool.functional.ExecutionFlowTools;
import io.metersphere.agent.service.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExecutionFlowToolContractTests {
  @Test void allNineToolsAdvertiseAndValidateNativeContracts() throws Exception {
    var config=new ExecutionFlowTools();int count=0;
    for(var method:ExecutionFlowTools.class.getDeclaredMethods()){
      if(!method.isAnnotationPresent(org.springframework.context.annotation.Bean.class))continue;
      Object[] dependencies=Arrays.stream(method.getParameterTypes()).map(org.mockito.Mockito::mock).toArray();
      var handler=(AgentMcpToolHandler)method.invoke(config,dependencies);count++;
      assertTrue(handler.name().startsWith("metersphere.execution_flow."));assertEquals("USER_RBAC",handler.requiredScope());
      var schema=handler.inputSchema();assertEquals(false,schema.get("additionalProperties"));
      assertThrows(RuntimeException.class,()->AgentMcpArgumentValidation.validate(schema,Map.of("projectId","p")));
      var properties=(Map<?,?>)schema.get("properties");assertTrue(properties.containsKey("sessionId"));
      if(!handler.readOnlyHint())assertTrue(properties.containsKey("requestId"));
    }
    assertEquals(9,count);
  }
  @Test void explicitFlowWriteBypassesGenericCacheBecauseServiceUsesLockedReceipts(){
    assertEquals(true,org.springframework.test.util.ReflectionTestUtils.invokeMethod(AgentMcpStreamableService.class,"bypassesGenericIdempotency","metersphere.execution_flow.boundary"));
  }
}
