package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import io.metersphere.agent.controller.CaseAssetTemplateController;
import io.metersphere.agent.security.*;
import io.metersphere.agent.tool.*;
import io.metersphere.functional.service.*;
import io.metersphere.system.domain.AgentToken;
import io.metersphere.system.dto.sdk.*;
import io.metersphere.system.utils.SessionUtils;
import io.metersphere.sdk.util.Translator;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
class CaseAssetTemplateServiceTests {
 JdbcTemplate jdbc(){var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:template_"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));jdbc.execute("CREATE TABLE case_asset_catalog(id varchar(64),organization_id varchar(64),hub_module_id varchar(64),deleted boolean)");jdbc.execute("CREATE TABLE functional_case_module(id varchar(64),project_id varchar(64))");jdbc.execute("CREATE TABLE project(id varchar(64),organization_id varchar(64),deleted boolean,enable boolean)");jdbc.update("INSERT INTO project VALUES('hub','org',0,1),('other-hub','foreign',0,1)");jdbc.update("INSERT INTO functional_case_module VALUES('module','hub'),('other-module','other-hub')");jdbc.update("INSERT INTO case_asset_catalog VALUES('catalog','org','module',0),('foreign','foreign','other-module',0)");return jdbc;}
 GlobalAssetAccess access(){var access=mock(GlobalAssetAccess.class);when(access.authorize(any(),anyString())).thenReturn(new GlobalAssetAccess.Scope("org","actor"));return access;}
 @Test void resolvesRealCatalogHubAndRejectsForeignResourceBeforeGeneration()throws Exception{
  var jdbc=jdbc();var excel=mock(FunctionalCaseFileService.class);var xmind=mock(FunctionalCaseXmindService.class);var global=access();
  doAnswer(inv->{((OutputStream)inv.getArgument(1)).write(new byte[]{1,2});return null;}).when(excel).writeExcelTemplate(eq("hub"),any());
  var service=new CaseAssetTemplateService(global,jdbc,excel,xmind);
  assertArrayEquals(new byte[]{1,2},service.template("context-business-project","catalog","Excel").bytes());verify(excel).writeExcelTemplate(eq("hub"),any());verify(excel,never()).writeExcelTemplate(eq("context-business-project"),any());
  assertThrows(Exception.class,()->service.template("context-business-project","foreign","Excel"));verifyNoInteractions(xmind);
  when(global.authorize("denied","CASE_ASSET:READ")).thenThrow(AgentBusinessAccess.denied());assertThrows(Exception.class,()->service.template("denied","catalog","Excel"));
 }
 @Test void enforcesWriteTimeAndSeparateNativeBudget()throws Exception{
  var sink=new CaseAssetTemplateService.LimitedOutput(3);sink.write(new byte[]{1,2});assertThrows(IOException.class,()->sink.write(new byte[]{3,4}));assertEquals(2,sink.size());assertTrue(sink.exceeded);
  var excel=mock(FunctionalCaseFileService.class);doAnswer(inv->{var output=(OutputStream)inv.getArgument(1);byte[] block=new byte[4096];for(int i=0;i<17;i++)output.write(block);return null;}).when(excel).writeExcelTemplate(anyString(),any());
  var service=new CaseAssetTemplateService(access(),jdbc(),excel,mock(FunctionalCaseXmindService.class));
  var error=assertThrows(Exception.class,()->service.templateForTool("p","catalog","Excel"));assertEquals("用例模板超过工具返回预算，请在页面下载",error.getMessage());assertEquals(17*4096,service.template("p","catalog","Excel").bytes().length);
 }
 @Test void actualNonAsciiGeneratorsSurviveNativeToolAndStreamableEnvelopeWithoutTruncation()throws Exception{
  var jdbc=jdbc();var global=access();var excel=spy(new FunctionalCaseFileService());
  var fields=new ArrayList<TemplateCustomFieldDTO>();
  for(int i=0;i<8;i++){var field=new TemplateCustomFieldDTO();field.setFieldId("f"+i);field.setFieldName(i==0?"中文优先级":"中文字段"+i);field.setType("SELECT");field.setInternalFieldKey(i==0?"functional_priority":"custom"+i);var option=new io.metersphere.system.domain.CustomFieldOption();option.setValue("P1");option.setText("中文选项"+i);field.setOptions(List.of(option));fields.add(field);}
  doReturn(fields).when(excel).getCustomFields("hub");var xmind=new FunctionalCaseXmindService();ReflectionTestUtils.setField(xmind,"functionalCaseFileService",excel);
  var templates=new CaseAssetTemplateService(global,jdbc,excel,xmind);
  var manager=new CaseAssetManagementMcpService(mock(io.metersphere.functional.asset.service.CaseAssetService.class),mock(io.metersphere.functional.asset.service.CaseAssetSystemService.class),mock(CaseAssetBatchService.class),global,mock(AgentOperationExecutor.class),jdbc,new com.fasterxml.jackson.databind.ObjectMapper(),mock(jakarta.validation.Validator.class),mock(io.metersphere.functional.asset.service.CaseAssetExportAccess.class),excel,mock(FunctionalCaseExportTaskService.class));ReflectionTestUtils.setField(manager,"templates",templates);
  var handler=new CaseAssetManagementMcpTools().caseAssetManage(manager);var streamable=new AgentMcpStreamableService();ReflectionTestUtils.setField(streamable,"agentMcpToolRegistry",new AgentMcpToolRegistry(List.of(handler)));ReflectionTestUtils.setField(streamable,"runtimeRoleAccess",mock(AgentRuntimeRoleAccess.class));ReflectionTestUtils.setField(streamable,"safeErrorMapper",new AgentSafeErrorMapper());var limiter=mock(AgentTokenRateLimiter.class);when(limiter.tryAcquireTool(anyString(),anyString())).thenReturn(true);ReflectionTestUtils.setField(streamable,"agentTokenRateLimiter",limiter);
  var token=new AgentToken();token.setId("token");token.setUserId("actor");AgentTokenContext.set(token);var user=mock(SessionUser.class);when(user.getId()).thenReturn("actor");
  try(var session=mockStatic(SessionUtils.class);var translation=mockStatic(Translator.class)){
   session.when(SessionUtils::getUser).thenReturn(user);session.when(SessionUtils::getUserId).thenReturn("actor");session.when(SessionUtils::getCurrentOrganizationId).thenReturn("org");translation.when(()->Translator.get(anyString())).thenAnswer(i->"中文_"+i.getArgument(0));
   for(String type:List.of("Excel","Xmind")){
    var response=streamable.handle(Map.of("jsonrpc","2.0","id","template","method","tools/call","params",Map.of("name",handler.name(),"arguments",Map.of("sourceProjectId","business-project","action","template","catalogId","catalog","type",type))));
    assertFalse(response.containsKey("error"),()->response.toString());
    String wire=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(response);assertTrue(wire.getBytes(StandardCharsets.UTF_8).length<200000);
    var tree=new com.fasterxml.jackson.databind.ObjectMapper().readTree(wire).path("result");var data=tree.path("structuredContent").path("result");
    byte[] bytes=Base64.getDecoder().decode(data.path("base64").asText());assertEquals(bytes.length,data.path("total").asInt());assertTrue(data.path("complete").asBoolean());assertEquals(org.apache.commons.codec.digest.DigestUtils.sha256Hex(bytes),data.path("sha256").asText());assertEquals(data.path("base64").asText(),new com.fasterxml.jackson.databind.ObjectMapper().readTree(tree.path("content").get(0).path("text").asText()).path("base64").asText());
    String xml=zip(bytes);assertTrue(xml.contains("中文"));if(type.equals("Excel")){checkExcelImport(excel,bytes);try(var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(bytes))){assertEquals("中文优先级",workbook.getSheetAt(0).getRow(0).getCell(6).getStringCellValue());assertEquals("中文选项0",workbook.getSheetAt(0).getRow(1).getCell(6).getStringCellValue());assertTrue(workbook.getSheetAt(0).getLastRowNum()>=4);}}else assertTrue(xml.contains("中文字段"));
    var http=new CaseAssetTemplateController(templates).template("catalog",type,null);assertEquals(200,http.getStatusCode().value());zip(http.getBody());
   }
   doAnswer(inv->{((OutputStream)inv.getArgument(1)).write(new byte[65537]);return null;}).when(excel).writeExcelTemplate(eq("hub"),any());
   var oversized=streamable.handle(Map.of("jsonrpc","2.0","id","too-big","method","tools/call","params",Map.of("name",handler.name(),"arguments",Map.of("sourceProjectId","business-project","action","template","catalogId","catalog","type","Excel"))));
   var errorTree=new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(oversized);assertEquals("CASE_ASSET_TEMPLATE_LIMIT",errorTree.path("error").path("data").path("code").asText());assertFalse(errorTree.has("result"));assertFalse(errorTree.toString().contains("base64"));
  }finally{AgentTokenContext.clear();}
 }

 private void checkExcelImport(FunctionalCaseFileService excel,byte[] bytes)throws Exception{
  var helperClass=io.metersphere.system.dto.excel.FunctionalCaseExcelValidateHelper.class;Object previous=ReflectionTestUtils.getField(helperClass,"excelValidateHelper");
  try(var factory=jakarta.validation.Validation.buildDefaultValidatorFactory();var beans=mockStatic(io.metersphere.sdk.util.CommonBeanFactory.class);var validators=mockStatic(io.metersphere.functional.excel.validate.CustomFieldValidatorFactory.class)){
   var helper=new io.metersphere.system.dto.excel.FunctionalCaseExcelValidateHelper();ReflectionTestUtils.setField(helper,"validator",factory.getValidator());helper.initialize();
   beans.when(()->io.metersphere.sdk.util.CommonBeanFactory.getBean(FunctionalCaseService.class)).thenReturn(mock(FunctionalCaseService.class));
   validators.when(()->io.metersphere.functional.excel.validate.CustomFieldValidatorFactory.getValidatorMap("hub")).thenReturn(new HashMap<>(Map.of("SELECT",new io.metersphere.functional.excel.validate.CustomFieldSelectValidator())));
   var request=new io.metersphere.functional.request.FunctionalCaseImportRequest();request.setProjectId("hub");request.setModuleId("module");request.setAssetCatalogImport(true);
   var response=excel.preCheckExcel(request,new org.springframework.mock.web.MockMultipartFile("file","template.xlsx","application/octet-stream",bytes));
   assertEquals(0,response.getFailCount(),()->response.getErrorMessages().toString());assertEquals(4,response.getSuccessCount());
  }finally{ReflectionTestUtils.setField(helperClass,"excelValidateHelper",previous);}
 }
 private String zip(byte[] bytes)throws Exception{var text=new StringBuilder();int entries=0;try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))){for(ZipEntry e;(e=zip.getNextEntry())!=null;){byte[] content=zip.readAllBytes();var crc=new CRC32();crc.update(content);assertEquals(e.getCrc(),crc.getValue());if(e.getName().endsWith(".xml"))text.append(new String(content,StandardCharsets.UTF_8));entries++;}}assertTrue(entries>0);return text.toString();}
}
