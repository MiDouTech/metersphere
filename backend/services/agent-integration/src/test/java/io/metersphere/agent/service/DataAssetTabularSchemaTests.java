package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
class DataAssetTabularSchemaTests {
  @Test void legacyArchiveHeadersDoNotHideIndividualBusinessRecords() {
    Object content=Map.of("resultSource","AGENT_REPORTED","records",List.of(Map.of("sourceObjectId","1","values",Map.of("activityId","1"))));
    var oldSchema=Map.of("headerMode","NONE","columns",List.of(Map.of("name","records","sourceKey","records"),Map.of("name","resultSource","sourceKey","resultSource")));
    var schema=assertDoesNotThrow(()->DataAssetTabularSchema.resolve("JSON",content,oldSchema));
    var fields=DataAssetTabularSchema.fields(DataAssetRecordService.project("JSON",content).getFirst(),schema);
    assertEquals("1",fields.get("来源对象编号"));
    assertEquals(Map.of("activityId","1"),fields.get("业务数据"));
  }
  @Test void realParserPreservesChineseZerosAndQuotedNewlines() {
    for(String format:List.of("TXT","CSV")) {
      Object parsed=new DataAssetParser().parse("\uFEFF编号,说明\n001,\"含逗号,与\n换行\"\n".getBytes(StandardCharsets.UTF_8),format);
      var schema=DataAssetTabularSchema.resolve(format,parsed,Map.of("headerMode","FIRST_ROW"));
      var rows=DataAssetRecordService.project(format,parsed);
      assertEquals(2,rows.size());
      assertEquals("001",DataAssetTabularSchema.fields(rows.get(1),schema).get("编号"));
      assertEquals("含逗号,与\n换行",DataAssetTabularSchema.fields(rows.get(1),schema).get("说明"));
    }
  }
  @Test void rejectsInvalidHeadersAndMismatchedRows() {
    for(String text:List.of("a,a\n1,2","a,\n1,2","a,b\n1")) {
      Object parsed=new DataAssetParser().parse(text.getBytes(StandardCharsets.UTF_8),"CSV");
      assertThrows(io.metersphere.sdk.exception.MSException.class,()->DataAssetTabularSchema.resolve("CSV",parsed,Map.of("headerMode","FIRST_ROW")));
    }
  }
  @Test void malformedConfigurationDoesNotSilentlyBecomeNone() {
    var content=Map.of("rows",List.of(List.of("a")));
    assertThrows(io.metersphere.sdk.exception.MSException.class,()->DataAssetTabularSchema.resolve("CSV",content,"FIRST_ROW"));
    assertThrows(io.metersphere.sdk.exception.MSException.class,()->DataAssetTabularSchema.resolve("CSV",content,Map.of("columns","invalid")));
  }
  @Test void legacyNoneKeepsAllRecordsAndNamesCanChange() {
    var content=Map.of("rows",List.of(List.of("001","中文"),List.of("002","值")));
    assertEquals("NONE",DataAssetTabularSchema.resolve("CSV",content,null).get("headerMode"));
    var schema=DataAssetTabularSchema.resolve("CSV",content,Map.of("headerMode","NONE","columns",List.of(Map.of("name","编号"),Map.of("name","说明"))));
    assertEquals("001",DataAssetTabularSchema.fields(List.of("001","中文"),schema).get("编号"));
  }
  @Test void xlsxSheetsHaveValidatedIndependentHeaders() throws Exception {
    byte[] bytes;
    try(var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook();var out=new java.io.ByteArrayOutputStream()) {
      for(String name:List.of("一","二")) {var sheet=workbook.createSheet(name);sheet.createRow(0).createCell(0).setCellValue("编号");sheet.createRow(1).createCell(0).setCellValue("001");}
      workbook.write(out);bytes=out.toByteArray();
    }
    var parsed=new DataAssetParser().parse(bytes,"XLSX");var schema=DataAssetTabularSchema.resolve("XLSX",parsed,Map.of("headerMode","FIRST_ROW"));
    assertEquals(Set.of(0,2),DataAssetTabularSchema.headers("XLSX",parsed,schema));
    assertEquals("001",DataAssetTabularSchema.fields(DataAssetRecordService.project("XLSX",parsed).get(1),schema).get("编号"));
  }
  @Test void jsonObjectFieldsAndArrayHeadersAreRealParserValues() {
    var parser=new DataAssetParser();var object=parser.parse("[{\"编号\":\"001\",\"名称\":\"中文\"}]".getBytes(StandardCharsets.UTF_8),"JSON");
    var schema=DataAssetTabularSchema.resolve("JSON",object,null);assertEquals("001",DataAssetTabularSchema.fields(((List<?>)object).getFirst(),schema).get("编号"));
    var renamed=DataAssetTabularSchema.resolve("JSON",object,Map.of("columns",List.of(Map.of("name","编号别名"),Map.of("name","名称别名"))));
    var sorted=new TreeMap<String,Object>();((Map<?,?>)((List<?>)object).getFirst()).forEach((key,value)->sorted.put(key.toString(),value));
    assertEquals("001",DataAssetTabularSchema.fields(sorted,renamed).get("编号别名"));
    var array=parser.parse("[[\"编号\"],[\"001\"]]".getBytes(StandardCharsets.UTF_8),"JSON");
    assertEquals("FIRST_ROW",DataAssetTabularSchema.resolve("JSON",array,Map.of("headerMode","FIRST_ROW")).get("headerMode"));
  }
}
