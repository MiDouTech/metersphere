package io.metersphere.agent.tool;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import io.metersphere.agent.service.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
class AssetGovernanceMcpToolTests {
 @Test void businessNativeRejectsUnknownActionBeforeDomainDispatch(){
  var service=mock(BusinessAssetManagementMcpService.class);var tool=new BusinessAssetManagementMcpTools().businessAssetManagement(service);
  assertThrows(io.metersphere.sdk.exception.MSException.class,()->tool.execute(Map.of("sourceProjectId","p","action","execute_sql")));
  verifyNoInteractions(service);
 }
 @Test void governanceNativeValidatesBoundsBeforeDomainDispatch(){
  var service=mock(TestAssetGovernanceMcpService.class);var tool=new TestAssetGovernanceMcpTools().testAssetGovernance(service);
  assertThrows(io.metersphere.sdk.exception.MSException.class,()->tool.execute(Map.of("sourceProjectId","p","action","global_versions","pageSize",101)));
  verifyNoInteractions(service);
 }
 @Test void nativeManagementPreservesExactConfirmedArgumentsWithoutScopeAddition(){
  var service=mock(BusinessAssetManagementMcpService.class);var tool=new BusinessAssetManagementMcpTools().businessAssetManagement(service);
  var args=Map.<String,Object>of("sourceProjectId","p","action","archive","id","asset","archived",false,"revision",2,"requestId","stable","reason","恢复","confirm",true);
  when(service.execute(args)).thenReturn(Map.of("archived",false));
  assertEquals(Map.of("archived",false),tool.execute(args));assertEquals("USER_RBAC",tool.requiredScope());verify(service).execute(args);
 }
}
