package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import io.metersphere.agent.tool.BuiltinAgentMcpToolConfig;
class BusinessKnowledgeMcpToolsTests {
 @Test void oldReadToolsDelegateOnlyToKnowledgeBoundary(){var service=mock(BusinessKnowledgeService.class);var config=new BuiltinAgentMcpToolConfig();when(service.list("p","",false)).thenReturn(List.of(Map.of("projection","KNOWLEDGE")));assertTrue(config.businessAssetSearchTool(service).execute(Map.of("sourceProjectId","p")).toString().contains("KNOWLEDGE"));config.businessAssetGetTool(service).execute(Map.of("sourceProjectId","p","assetId","a"));verify(service).detail("p","a");}
 @Test void uploadRetainsSchema2StructureAndLegacyUsesSameIsolationService(){var service=mock(BusinessKnowledgeService.class);var config=new BuiltinAgentMcpToolConfig();var tool=config.businessAssetUploadTool(service,mock(jakarta.validation.Validator.class));for(String schema:List.of("1.0","2.0","3.0")){var request=new LinkedHashMap<String,Object>(Map.of("sourceProjectId","p","schemaVersion",schema,"requestId","r-"+schema,"baseVersion",0,"knowledge","3.0".equals(schema)?BusinessKnowledgeDocumentTests.fixture():BusinessKnowledgeContractTests.fixture()));if("3.0".equals(schema))request.put("source",Map.of("taskId","session","executorId","executor"));tool.execute(request);verify(service).upload(argThat(r->schema.equals(r.get("schemaVersion"))&&r.containsKey("knowledge")));}assertTrue(tool.inputSchema().toString().contains("knowledge"));assertTrue(tool.description().contains("isolated drafts"));}
 @Test void streamableUploadValidatesActualLegacyAndSchema2Payloads(){
 var domain=mock(BusinessKnowledgeService.class);when(domain.upload(anyMap())).thenReturn(Map.of("state","DRAFT"));var handler=new BuiltinAgentMcpToolConfig().businessAssetUploadTool(domain,mock(jakarta.validation.Validator.class));
 var stream=new AgentMcpStreamableService();var registry=new io.metersphere.agent.tool.AgentMcpToolRegistry(List.of(handler));
 org.springframework.test.util.ReflectionTestUtils.setField(stream,"agentMcpToolRegistry",registry);org.springframework.test.util.ReflectionTestUtils.setField(stream,"runtimeRoleAccess",mock(AgentRuntimeRoleAccess.class));org.springframework.test.util.ReflectionTestUtils.setField(stream,"safeErrorMapper",new AgentSafeErrorMapper());
 var limiter=mock(io.metersphere.agent.security.AgentTokenRateLimiter.class);when(limiter.tryAcquireTool(anyString(),anyString())).thenReturn(true);org.springframework.test.util.ReflectionTestUtils.setField(stream,"agentTokenRateLimiter",limiter);
 var token=new io.metersphere.system.domain.AgentToken();token.setId("token");token.setUserId("actor");io.metersphere.agent.security.AgentTokenContext.set(token);
 try {for(String version:List.of("1.0","2.0","3.0")){var args=new LinkedHashMap<String,Object>(Map.of("sourceProjectId","p","schemaVersion",version,"idempotencyKey","legacy-key","baseVersion",0,"knowledge","3.0".equals(version)?BusinessKnowledgeDocumentTests.fixture():BusinessKnowledgeContractTests.fixture(),"source",Map.of("taskId","session","executorId","executor")));assertNull(call(stream,args).get("error"));verify(domain).upload(argThat(r->version.equals(r.get("schemaVersion"))&&r.containsKey("source")));}
 var missingSource=new LinkedHashMap<String,Object>(Map.of("sourceProjectId","p","schemaVersion","3.0","requestId","missing-source","baseVersion",0,"knowledge",BusinessKnowledgeDocumentTests.fixture()));
 clearInvocations(domain);assertNotNull(call(stream,missingSource).get("error"));verifyNoInteractions(domain);
 missingSource.put("source",Map.of("taskId","session","executorId","executor"));assertNull(call(stream,missingSource).get("error"));verify(domain).upload(argThat(r->r.containsKey("source")));
 var bad=new LinkedHashMap<String,Object>(Map.of("sourceProjectId","p","projectId","other","schemaVersion","1.0","requestId","r"));assertNotNull(call(stream,bad).get("error"));bad.remove("projectId");bad.put("unknown",true);assertNotNull(call(stream,bad).get("error"));
 }finally{io.metersphere.agent.security.AgentTokenContext.clear();}
 }
 private static Map<String,Object> call(AgentMcpStreamableService s,Map<String,Object> args){return s.handle(Map.of("jsonrpc","2.0","id",1,"method","tools/call","params",Map.of("name","metersphere.business_asset.upload","arguments",args)));}
 @Test void nativeKnowledgeGetDoesNotExpandExecutionRecords(){
 var service=mock(BusinessKnowledgeService.class);when(service.knowledge("p","a",null)).thenReturn(Map.of("projection","KNOWLEDGE"));var tool=new io.metersphere.agent.tool.BusinessKnowledgeMcpTools().knowledgeGet(service);
 assertEquals(Map.of("projection","KNOWLEDGE"),tool.execute(Map.of("sourceProjectId","p","assetId","a","includeExecutionFacts",false)));
 assertEquals("EXECUTION_RECORDS_SEPARATE",assertThrows(BusinessGovernanceException.class,()->tool.execute(Map.of("sourceProjectId","p","assetId","a","includeExecutionFacts",true))).code());verify(service,times(1)).knowledge("p","a",null);
 }
 @Test void nativeRecordListForwardsBoundedCursor(){var records=mock(BusinessReuseRecordService.class);var tool=new io.metersphere.agent.tool.BusinessKnowledgeMcpTools().reuseRecordList(records);tool.execute(Map.of("sourceProjectId","p","assetId","a","size",20,"cursor","opaque-cursor"));verify(records).list("p","a",1,20,"opaque-cursor",null,null,null,null,null);tool.execute(Map.of("sourceProjectId","p","sourceType","TASK","sourceId","attempt","status","FAIL","knowledgeUsage","NONE","keyword","attempt"));verify(records).list("p",null,1,20,null,"TASK","attempt","FAIL","NONE","attempt");assertThrows(RuntimeException.class,()->tool.execute(Map.of("sourceProjectId","p","assetId","a","cursor","x".repeat(513))));}
}
