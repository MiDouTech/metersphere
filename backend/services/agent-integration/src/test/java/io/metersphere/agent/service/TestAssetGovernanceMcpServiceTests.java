package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
class TestAssetGovernanceMcpServiceTests {
 @Test void closedWriteGateRejectsNewButAllowsAuthorizedReplayAndReads(){
  var domain=mock(TestAssetGovernanceService.class);var global=mock(GlobalAssetAccess.class);var receipts=mock(AgentOperationExecutor.class);
  when(global.context("p")).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
  when(global.authorize(eq("p"),anyString())).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
  when(domain.withTokenContext(eq("p"),any())).thenAnswer(inv->((Supplier<?>)inv.getArgument(1)).get());
  var service=new TestAssetGovernanceMcpService(domain,mock(GlobalAssetCatalogService.class),global,receipts,new ObjectMapper(),mock(jakarta.validation.Validator.class));
  org.springframework.test.util.ReflectionTestUtils.setField(service,"writesEnabled",false);
  var args=Map.<String,Object>of("sourceProjectId","p","action","category_create","requestId","r","confirm",true,"data",Map.of("name","category"));
  when(receipts.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();return ((Supplier<?>)inv.getArgument(5)).get();});
  var error=assertThrows(io.metersphere.sdk.exception.MSException.class,()->service.execute(args));assertEquals("MCP_BUSINESS_WRITE_DISABLED",error.getMessage());verify(domain,never()).create(any());
  when(receipts.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();return Map.of("cached",true);});
  assertEquals(Map.of("cached",true),service.execute(args));
  when(global.authorize("p","TEST_ASSET_CATEGORY:MANAGE")).thenThrow(AgentBusinessAccess.denied());assertThrows(Exception.class,()->service.execute(args));
  assertDoesNotThrow(()->service.execute(Map.of("sourceProjectId","p","action","categories")));
 }
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.ValueSource(strings={"publish_version","deprecate_version"})
 void versionManagementDelegatesAndKeepsReplayAuthorizationAndGate(String action){
  var domain=mock(TestAssetGovernanceService.class);var global=mock(GlobalAssetAccess.class);var receipts=mock(AgentOperationExecutor.class);var catalog=mock(TestAssetCatalogService.class);var business=mock(AgentBusinessAccess.class);
  when(global.context("p")).thenReturn(new GlobalAssetAccess.Scope("org","actor"));when(global.context("foreign")).thenThrow(AgentBusinessAccess.denied());
  when(domain.withTokenContext(eq("p"),any())).thenAnswer(inv->((Supplier<?>)inv.getArgument(1)).get());
  var service=new TestAssetGovernanceMcpService(domain,mock(GlobalAssetCatalogService.class),global,receipts,new ObjectMapper(),mock(jakarta.validation.Validator.class));
  org.springframework.test.util.ReflectionTestUtils.setField(service,"catalog",catalog);org.springframework.test.util.ReflectionTestUtils.setField(service,"businessAccess",business);
  var item=new io.metersphere.agent.dto.TestAssetCatalogItemDTO();item.setId("asset");
  var version=new io.metersphere.agent.dto.TestAssetVersionDTO();version.setId("version");version.setProjectId("p");version.setAssetType("DOCUMENT");version.setAssetId("asset");version.setContentSnapshot("frozen snapshot");
  when(catalog.sourceVersion("p","p","version")).thenReturn(version);when(catalog.sourcePublishAsset("p","p","DOCUMENT","asset")).thenReturn(item);when(catalog.sourceDeprecateVersion("p","p","version","DOCUMENT","asset")).thenReturn(version);
  Map<String,Object> stored=new HashMap<>();
  when(receipts.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();String key=inv.getArgument(1);Object canonical=inv.getArgument(2);if(stored.containsKey(key)){if(!stored.get(key+"args").equals(canonical))throw new io.metersphere.sdk.exception.MSException("IDEMPOTENCY_CONFLICT");return stored.get(key);}Object result=((Supplier<?>)inv.getArgument(5)).get();stored.put(key,result);stored.put(key+"args",canonical);return result;});
  var args=new HashMap<String,Object>(Map.of("sourceProjectId","p","action",action,"assetType","DOCUMENT","id","asset","versionId","version","confirm",true,"requestId","r"));
  Object result=service.execute(args);assertEquals(result,service.execute(args));
  if(action.equals("publish_version"))verify(catalog,times(1)).sourcePublishAsset("p","p","DOCUMENT","asset");else verify(catalog,times(1)).sourceDeprecateVersion("p","p","version","DOCUMENT","asset");
  var conflict=new HashMap<>(args);conflict.put("projectId","p");assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(io.metersphere.sdk.exception.MSException.class,()->service.execute(conflict)).getMessage());
  var cross=new HashMap<>(args);cross.put("projectId","foreign");assertThrows(Exception.class,()->service.execute(cross));
  org.springframework.test.util.ReflectionTestUtils.setField(service,"writesEnabled",false);assertEquals(result,service.execute(args));var fresh=new HashMap<>(args);fresh.put("requestId","new");assertEquals("MCP_BUSINESS_WRITE_DISABLED",assertThrows(io.metersphere.sdk.exception.MSException.class,()->service.execute(fresh)).getMessage());
  doThrow(AgentBusinessAccess.denied()).when(business).project("p","TEST_ASSET_VERSION:MANAGE",true);assertThrows(Exception.class,()->service.execute(args));
  assertEquals("frozen snapshot",version.getContentSnapshot());verify(catalog,atLeast(1)).sourceDetail("p","p","DOCUMENT","asset");
 }

}
