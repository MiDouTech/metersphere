package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
class AssetImportGuidanceServiceTests {
 @Test void packagedExamplesAreExactBrowserDownloadsAndActualParserInputs()throws Exception{
  var guidance=new AssetImportGuidanceService().guidance();
  var mapper=new com.fasterxml.jackson.databind.ObjectMapper();var validator=jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator();
  Path root=Path.of("").toAbsolutePath();while(!Files.exists(root.resolve("backend/framework/domain")))root=root.getParent();
  for(var entry:(List<Map<String,Object>>)guidance.get("examples")){
   String name=entry.get("fileName").toString(),text=entry.get("content").toString();byte[] original=Files.readAllBytes(root.resolve("docs/implementation/test-assets-governance-20261130/examples").resolve(name));
   assertEquals(org.apache.commons.codec.digest.DigestUtils.sha256Hex(original),entry.get("sha256"));assertEquals(new String(original,StandardCharsets.UTF_8),text);
   if(name.startsWith("测试数据")){
    String format=name.substring(name.lastIndexOf('.')+1).toUpperCase(Locale.ROOT);Object parsed=new DataAssetParser().parse(original,format);
    String mode=Set.of("CSV","TXT").contains(format)?"FIRST_ROW":"NONE";var schema=DataAssetTabularSchema.resolve(format,parsed,Map.of("headerMode",mode));
    assertFalse(((List<?>)schema.get("columns")).isEmpty());
    if(Set.of("CSV","TXT").contains(format)){
      var columns=(List<?>)schema.get("columns");assertEquals(5,columns.size());
      assertEquals("小标",((Map<?,?>)columns.get(2)).get("name"));
      assertEquals("智能营销码流水号",((Map<?,?>)columns.get(3)).get("name"));
      var rows=DataAssetRecordService.project(format,parsed);
      var headers=DataAssetTabularSchema.headers(format,parsed,schema);
      assertEquals(Set.of(0),headers);assertEquals(2,rows.size()-headers.size());
      var first=DataAssetTabularSchema.fields(rows.get(1),schema);
      assertEquals("0103201",first.get("中标"));assertEquals("09123273",first.get("小标"));assertEquals("00300001",first.get("智能营销码流水号"));
      assertEquals("00300002",DataAssetTabularSchema.fields(rows.get(2),schema).get("智能营销码流水号"));
    }
   }else if(name.startsWith("业务资产")&&name.endsWith(".json")){
    var request=mapper.readValue(text,io.metersphere.agent.dto.BusinessAssetSubmission.class);assertTrue(validator.validate(request).isEmpty());assertEquals("1.0",request.schemaVersion());
   }else if(name.startsWith("公共配置")){
    var rows=mapper.readTree(text);assertTrue(rows.isArray());assertTrue(rows.size()>0&&rows.size()<=100);
    for(var row:rows){var request=mapper.treeToValue(row,io.metersphere.agent.dto.SharedConfigurationSave.class);assertTrue(validator.validate(request).isEmpty());assertEquals("PLAIN",request.kind());}
   }else assertTrue(text.startsWith("# "));
  }
 }
}
