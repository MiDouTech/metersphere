package io.metersphere.agent.service;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class ExecutionCompositionProgressTests extends ExecutionPlanServiceTests {
 @Test void nodeEnvelopeRoundTripsThroughOwnedProgressAndBlocksFlowFinish() throws Exception {
  plan();jdbc.execute("DROP TABLE ai_execution_reuse_progress");for(String sql:Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_174__execution_reuse_packages.sql")).split(";"))if(!sql.isBlank())jdbc.execute(sql);
  var access=mock(AgentExecutionReuseAccess.class);when(access.authorize(anyString(),anyBoolean(),anyString(),anyString())).thenReturn("actor");var packages=new AgentExecutionPackageService(jdbc,access);var progress=new AgentExecutionProgressService(jdbc,packages,mock(ExternalExecutorService.class),mock(AgentTaskClaimService.class));
  var fixture=ExecutionFlowSupport.read(Files.readString(Path.of("../../../metersphere-mcp/test/fixtures/composition-progress.json")));
  var args=new LinkedHashMap<String,Object>(Map.of("projectId","p","sourceType","EXTERNAL_SESSION","sourceId","s","ownerKey","owner-123456789012345678901234567890"));progress.claim(args);args.putAll(Map.of("requestId","composition-save","expectedRevision",0,"state",fixture));progress.save(args);assertEquals(List.of("order-1"),progress.get(args).get("requiresReconciliation"));assertEquals(List.of("order-1"),service.review(identity).get("unknownOperations"));
 }
 @Test void ordinaryProgressUpdatesCannotEraseNewProtocolUnknowns() throws Exception {
  jdbc.execute("DROP TABLE ai_execution_reuse_progress");for(String sql:Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_174__execution_reuse_packages.sql")).split(";"))if(!sql.isBlank())jdbc.execute(sql);
  var access=mock(AgentExecutionReuseAccess.class);when(access.authorize(anyString(),anyBoolean(),anyString(),anyString())).thenReturn("actor");var progress=new AgentExecutionProgressService(jdbc,new AgentExecutionPackageService(jdbc,access),mock(ExternalExecutorService.class),mock(AgentTaskClaimService.class));
  var args=new LinkedHashMap<String,Object>(Map.of("projectId","p","sourceType","EXTERNAL_SESSION","sourceId","s","ownerKey","owner-123456789012345678901234567890"));progress.claim(args);var fixture=ExecutionFlowSupport.read(Files.readString(Path.of("../../../metersphere-mcp/test/fixtures/composition-progress.json")));args.putAll(Map.of("requestId","first","expectedRevision",0,"state",fixture));progress.save(args);
  args.putAll(Map.of("requestId","ledger","expectedRevision",1,"state",Map.of("knowledgeLedger",List.of("fixed-version"),"stage","later")));progress.save(args);var restored=progress.get(args);assertEquals(List.of("order-1"),restored.get("requiresReconciliation"));assertEquals(List.of("fixed-version"),((Map<?,?>)restored.get("state")).get("knowledgeLedger"));
  args.putAll(Map.of("requestId","erase","expectedRevision",2,"state",Map.of("actions",List.of())));assertThrows(BusinessGovernanceException.class,()->progress.save(args));
  args.putAll(Map.of("requestId","invented-confirmation","state",Map.of("actions",List.of(Map.of("operationKey","order-1","sideEffect",true,"status","CONFIRMED")))));assertThrows(BusinessGovernanceException.class,()->progress.save(args));
  jdbc.update("INSERT INTO external_executor_event(id,session_id,request_key,event_type,stage,outcome,create_time) VALUES('proof','s',?,'OBSERVATION','FLOW','PASSED',?)",ExecutionPlanService.observationRequestKey("s","write","order-1@progress:1","RECONCILE"),System.currentTimeMillis());var confirmed=new LinkedHashMap<String,Object>(fixture);var confirmedNode=new LinkedHashMap<String,Object>((Map<String,Object>)((Map<?,?>)fixture.get("nodes")).get("write"));confirmedNode.putAll(Map.of("status","CONFIRMED","dispatched",true,"resolution","CONFIRMED_EXECUTED","reconciliationRef","proof","outputRef","receipt:one","outputHash","a".repeat(64),"assertionResults",Map.of("a",true)));var action=Map.<String,Object>of("operationKey","order-1","sideEffect",true,"status","CONFIRMED","nodeKey","write","compositionKey","a","dispatched",true,"resolution","CONFIRMED_EXECUTED","reconciliationRef","proof");confirmed.put("nodes",Map.of("write",confirmedNode));confirmed.put("actions",List.of(action));args.putAll(Map.of("requestId","real-confirmation","state",Map.of("executionComposition",confirmed,"actions",List.of(action))));progress.save(args);assertEquals(List.of(),progress.get(args).get("requiresReconciliation"));

 }
}
