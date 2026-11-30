package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
class BusinessAssetManagementMcpServiceTests {
 @Test void readsDelegateToAuthorizedDomainWithoutMutationReceipt(){
  var domain=mock(BusinessAssetService.class);var receipts=mock(AgentOperationExecutor.class);
  var service=new BusinessAssetManagementMcpService(domain,receipts,new ObjectMapper(),mock(jakarta.validation.Validator.class));
  var knowledge=mock(BusinessKnowledgeService.class);org.springframework.test.util.ReflectionTestUtils.setField(service,"knowledge",knowledge);
  when(knowledge.list("p","filter",true)).thenReturn(List.of(Map.of("id","asset")));
  assertEquals(List.of(Map.of("id","asset")),service.execute(Map.of("sourceProjectId","p","action","list","keyword","filter","archived",true)));
  verify(knowledge).list("p","filter",true);verifyNoInteractions(domain,receipts);
 }
 @Test void mutationsRequireExplicitConfirmationBeforeAnyWrite(){
  var domain=mock(BusinessAssetService.class);var receipts=mock(AgentOperationExecutor.class);
  var service=new BusinessAssetManagementMcpService(domain,receipts,new ObjectMapper(),mock(jakarta.validation.Validator.class));
  var knowledge=mock(BusinessKnowledgeService.class);org.springframework.test.util.ReflectionTestUtils.setField(service,"knowledge",knowledge);
  for(String action:List.of("archive","merge","select_version","legacy_import"))assertThrows(io.metersphere.sdk.exception.MSException.class,()->service.execute(Map.of("sourceProjectId","p","action",action,"id","asset","requestId","stable")));
  verifyNoInteractions(domain,receipts);
 }
 @Test void closedWriteGateRejectsNewDispatchButAllowsAuthorizedReceiptAndReads(){
  var domain=mock(BusinessAssetService.class);var receipts=mock(AgentOperationExecutor.class);var global=mock(GlobalAssetAccess.class);
  when(domain.globalAccess()).thenReturn(global);when(global.context("p")).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
  var service=new BusinessAssetManagementMcpService(domain,receipts,new ObjectMapper(),mock(jakarta.validation.Validator.class));
  var knowledge=mock(BusinessKnowledgeService.class);org.springframework.test.util.ReflectionTestUtils.setField(service,"knowledge",knowledge);
  org.springframework.test.util.ReflectionTestUtils.setField(service,"writesEnabled",false);
  var args=Map.<String,Object>of("sourceProjectId","p","action","archive","id","asset","revision",1,"reason","reason","archived",true,"confirm",true,"requestId","r");
  when(receipts.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();return ((java.util.function.Supplier<?>)inv.getArgument(5)).get();});
  var error=assertThrows(io.metersphere.sdk.exception.MSException.class,()->service.execute(args));assertEquals("MCP_BUSINESS_WRITE_DISABLED",error.getMessage());verify(domain,never()).archive(any(),any(),anyBoolean(),anyInt(),any());
  when(receipts.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();return Map.of("cached",true);});
  assertEquals(Map.of("cached",true),service.execute(args));
  doThrow(AgentBusinessAccess.denied()).when(domain).authorize("p",true);assertThrows(Exception.class,()->service.execute(args));
  assertDoesNotThrow(()->service.execute(Map.of("sourceProjectId","p","action","list")));
 }

}
