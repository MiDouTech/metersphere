package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.tool.CaseAssetManagementMcpTools;
import io.metersphere.functional.asset.dto.CaseAssetSystemRequest;
import io.metersphere.functional.asset.service.*;
import io.metersphere.functional.service.*;
import io.metersphere.system.domain.AgentToken;
import io.metersphere.system.dto.sdk.SessionUser;
import io.metersphere.system.utils.SessionUtils;
import java.util.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
class CaseAssetManagementMcpServiceTests {
 CaseAssetService assets=mock(CaseAssetService.class);CaseAssetSystemService systems=mock(CaseAssetSystemService.class);
 AgentOperationExecutor operations=mock(AgentOperationExecutor.class);GlobalAssetAccess access=mock(GlobalAssetAccess.class);
 jakarta.validation.Validator validator=mock(jakarta.validation.Validator.class);
 CaseAssetManagementMcpService service;org.mockito.MockedStatic<SessionUtils> session;
 @BeforeEach void setup(){
  when(access.authorize(anyString(),anyString())).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
  var token=new AgentToken();token.setId("token");token.setUserId("actor");AgentTokenContext.set(token);
  var user=mock(SessionUser.class);when(user.getId()).thenReturn("actor");session=mockStatic(SessionUtils.class);session.when(SessionUtils::getUser).thenReturn(user);session.when(SessionUtils::getCurrentOrganizationId).thenReturn("previous");
  service=new CaseAssetManagementMcpService(assets,systems,mock(CaseAssetBatchService.class),access,operations,mock(JdbcTemplate.class),new ObjectMapper(),validator,mock(CaseAssetExportAccess.class),mock(FunctionalCaseFileService.class),mock(FunctionalCaseExportTaskService.class));
 }
 @AfterEach void close(){session.close();AgentTokenContext.clear();}
 @Test void readsUseRoleAndDomainWithoutAWriteReceipt(){when(systems.list()).thenReturn(Map.of("systems",List.of()));assertEquals(Map.of("systems",List.of()),service.execute(Map.of("sourceProjectId","p","action","systems")));verify(access,atLeastOnce()).authorize("p","CASE_ASSET:READ");verifyNoInteractions(operations);session.verify(()->SessionUtils.setCurrentOrganizationId("org"));session.verify(SessionUtils::clearCurrentOrganizationId);session.verify(()->SessionUtils.setCurrentOrganizationId("previous"));}
 @Test void everyWriteRequiresConfirmation(){for(String action:List.of("system_create","module_create","classify","case_delete","attachment_upload")){var args=new HashMap<String,Object>();args.put("sourceProjectId","p");args.put("action",action);args.put("requestId","stable");assertThrows(Exception.class,()->service.execute(args));}verifyNoInteractions(operations,assets,systems);}
 @Test void organizationDenialPreventsDispatch(){when(access.authorize("p","CASE_ASSET:READ")).thenThrow(AgentBusinessAccess.denied());assertThrows(Exception.class,()->service.execute(Map.of("sourceProjectId","p","action","systems")));verifyNoInteractions(systems,operations);}
 @Test void writesReauthorizeInsideTheAtomicReceipt(){
  when(validator.validate(any())).thenReturn(Set.of());when(systems.saveSystem(isNull(),any())).thenReturn(Map.of("id","created"));
  when(operations.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();return ((Supplier<?>)inv.getArgument(5)).get();});
  var args=Map.<String,Object>of("sourceProjectId","p","action","system_create","requestId","r","confirm",true,"data",Map.of("name","system"));
  assertEquals(Map.of("result",Map.of("id","created")),service.execute(args));verify(access,atLeast(2)).authorize("p","CASE_ASSET:READ+ADD");verify(operations).execute(eq("case_asset.manage.system_create"),eq("r"),argThat(value->value instanceof Map<?,?> map && "org".equals(map.get("organizationId"))),eq(Map.class),any(),any());
 }
 @Test void roleRevocationOnReplayPreventsReturningCachedResponse(){
  when(access.authorize("p","CASE_ASSET:READ+ADD")).thenReturn(new GlobalAssetAccess.Scope("org","actor")).thenThrow(AgentBusinessAccess.denied());
  when(operations.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();return Map.of("cached",true);});
  assertThrows(Exception.class,()->service.execute(Map.of("sourceProjectId","p","action","system_create","requestId","r","confirm",true,"data",Map.of("name","system"))));verifyNoInteractions(systems);
 }
 @Test void schemaAndNodeProtocolCoverEveryActionAndRejectUnknownArguments(){
  var handler=new CaseAssetManagementMcpTools().caseAssetManage(mock(CaseAssetManagementMcpService.class));
  var fields=(Map<?,?>)handler.inputSchema().get("properties");var actions=(List<?>)((Map<?,?>)fields.get("action")).get("enum");
  assertEquals(CaseAssetManagementMcpService.READS.size()+CaseAssetManagementMcpService.WRITES.size(),actions.size());assertTrue(actions.containsAll(CaseAssetManagementMcpService.READS));assertTrue(actions.containsAll(CaseAssetManagementMcpService.WRITES));
  assertThrows(Exception.class,()->handler.execute(Map.of("sourceProjectId","p","action","systems","scope","admin")));
 }
 @Test void batchAdvanceUsesStoredActionPermissionWithoutAnUnrelatedUpdateGate(){
  var jdbc=(JdbcTemplate)org.springframework.test.util.ReflectionTestUtils.getField(service,"jdbc");
  var batches=(CaseAssetBatchService)org.springframework.test.util.ReflectionTestUtils.getField(service,"batches");
  when(jdbc.queryForList(startsWith("SELECT request_json FROM case_asset_batch_job WHERE id="),eq(String.class),eq("job"),eq("org"),eq("actor"))).thenReturn(List.of("{\"action\":\"DELETE\"}"));
  when(access.authorize("p","CASE_ASSET:READ+UPDATE")).thenThrow(AgentBusinessAccess.denied());
  when(batches.advance("job")).thenReturn(Map.of("id","job"));
  when(operations.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();return ((Supplier<?>)inv.getArgument(5)).get();});
  assertEquals(Map.of("result",Map.of("id","job")),service.execute(Map.of("sourceProjectId","p","action","batch_advance","id","job","requestId","r","confirm",true)));
  verify(access,atLeast(2)).authorize("p","CASE_ASSET:READ+DELETE");verify(access,never()).authorize("p","CASE_ASSET:READ+UPDATE");
 }

 @Test void closedWriteGateRejectsNewButAllowsAuthorizedReplayAndReads(){
  org.springframework.test.util.ReflectionTestUtils.setField(service,"writesEnabled",false);
  var args=Map.<String,Object>of("sourceProjectId","p","action","system_create","requestId","r","confirm",true,"data",Map.of("name","system"));
  when(operations.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();return ((Supplier<?>)inv.getArgument(5)).get();});
  var error=assertThrows(io.metersphere.sdk.exception.MSException.class,()->service.execute(args));assertEquals("MCP_BUSINESS_WRITE_DISABLED",error.getMessage());verifyNoInteractions(systems);
  when(operations.execute(anyString(),anyString(),any(),eq(Map.class),any(),any())).thenAnswer(inv->{((Runnable)inv.getArgument(4)).run();return Map.of("cached",true);});
  assertEquals(Map.of("cached",true),service.execute(args));
  when(access.authorize("p","CASE_ASSET:READ+ADD")).thenThrow(AgentBusinessAccess.denied());assertThrows(Exception.class,()->service.execute(args));
  assertDoesNotThrow(()->service.execute(Map.of("sourceProjectId","p","action","systems")));
 }

}
