package io.metersphere.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.sdk.exception.MSException;
import java.util.*;

/** Immutable version metadata; historical source classification is never inferred. */
final class DataAssetMetadata {
  private static final ObjectMapper JSON = new ObjectMapper();

  private DataAssetMetadata() {}

  static Map<String,Object> archiveReuse(Object content,String sourceId) {
    if(!DataAssetRecordService.isArchiveEnvelope(content)||!(((Map<?,?>)content).get("admission") instanceof Map<?,?>))return null;
    try {
      var definition=(Map<String,Object>)content;
      var assessment=new DatasetAdmissionService().assess(definition);
      if(!"REUSABLE".equals(assessment.get("admissionStatus"))||((Number)assessment.get("acceptedRecordCount")).intValue()!=((List<?>)definition.get("records")).size())return null;
      var info=new LinkedHashMap<String,Object>();
      for(String key:List.of("purpose","usageInstructions","environmentRef"))info.put(key,definition.get(key));
      info.put("reuseConditions","逐条遵守数据记录中的复用条件；使用前重新核对对象与业务状态");
      info.put("cleanupStatus","RETAINED");info.put("status","ACTIVE");
      java.time.Instant earliest=null;
      for(Object raw:(List<?>)definition.get("records"))if(((Map<?,?>)raw).get("validUntil") instanceof String date) {
        var instant=java.time.Instant.parse(date);if(earliest==null||instant.isBefore(earliest))earliest=instant;
      }
      if(earliest!=null)info.put("validUntil",earliest.toString());
      return (Map<String,Object>)reuse(info);
    }catch(RuntimeException failure) {
      DataAssetDiagnostics.failure(DataAssetMetadata.class,"DATASET_ARCHIVE_ADMISSION_FAILED",sourceId,"archive-admission",failure);
      return null; // Keep the original readable; an unqualified declaration stays pending.
    }
  }

  static Object reuse(Object input) {
    if(input==null)return null;
    if(!(input instanceof Map<?,?> map))throw new MSException("复用说明格式无效");
    var allowed=Set.of("purpose","usageInstructions","environmentRef","reuseConditions","cleanupStatus","status","validUntil");
    var result=new LinkedHashMap<String,Object>();
    for(var entry:map.entrySet()) {
      String key=String.valueOf(entry.getKey());Object value=entry.getValue();
      if(!allowed.contains(key))throw new MSException("复用说明包含不支持的字段，请勿提交密码或Token");
      if(value==null && "validUntil".equals(key)){result.put(key,null);continue;}
      if(!(value instanceof String text) || text.length()>("environmentRef".equals(key)?128:2000))throw new MSException("复用说明字段格式或长度无效");
      if(io.metersphere.agent.security.AgentSensitiveDataSanitizer.containsSensitive(text))throw new MSException("复用说明不能包含密码或Token");
      if("status".equals(key)&&!Set.of("ACTIVE","DISABLED").contains(text))throw new MSException("复用资格状态无效");
      if("cleanupStatus".equals(key)&&!Set.of("RETAINED","CLEANED","UNKNOWN").contains(text))throw new MSException("数据保留状态无效");
      if("validUntil".equals(key)&&!text.isBlank())try{java.time.Instant.parse(text);}catch(RuntimeException invalid){throw new MSException("有效期请使用UTC时间");}
      result.put(key,text.trim());
    }
    return result;
  }

  static String reuseState(Object name,Object input) {
    if(!(input instanceof Map<?,?> info))return "PENDING_CONFIRMATION";
    if("DISABLED".equals(info.get("status"))||"CLEANED".equals(info.get("cleanupStatus")))return "UNAVAILABLE";
    if(info.get("validUntil") instanceof String date&&!date.isBlank()&&!java.time.Instant.parse(date).isAfter(java.time.Instant.now()))return "EXPIRED";
    if(!DatasetAdmissionService.validBusinessName(Objects.toString(name,"").trim()))return "PENDING_CONFIRMATION";
    for(String field:List.of("purpose","usageInstructions","environmentRef","reuseConditions"))
      if(!(info.get(field) instanceof String text)||text.isBlank())return "PENDING_CONFIRMATION";
    return "RETAINED".equals(info.get("cleanupStatus"))?"REUSABLE":"PENDING_CONFIRMATION";
  }

  static Map<String, Object> decodeStored(Object value) {
    if (value instanceof java.sql.Clob clob) {
      try {
        return decode(clob.getSubString(1, Math.toIntExact(clob.length())));
      } catch (java.sql.SQLException failure) {
        DataAssetDiagnostics.failure(
            DataAssetMetadata.class,
            "DATA_ASSET_METADATA_DECODE_FAILURE",
            null,
            "metadata-read",
            failure);
        throw new MSException("数据版本元信息暂时无法读取");
      }
    }
    return decode((String) value);
  }

  static String encode(Object name, Object description, Object category, Object format) {
    return encode(name, description, category, format, null);
  }

  static String encode(Object name,Object description,Object category,Object format,Object schema) {
    return encode(name,description,category,format,schema,null);
  }

  static String encode(Object name,Object description,Object category,Object format,Object schema,Object reuse) {
    var value = new LinkedHashMap<String, Object>();
    value.put("name", name);
    value.put("description", description);
    value.put("categoryId", category);
    value.put("format", format);
    if(schema != null)value.put("tabularSchema",schema);
    if(reuse != null)value.put("reuse",reuse(reuse));
    value.put("admissionStatus",reuseState(name,reuse));
    if(reuse instanceof Map<?,?> info && info.get("validUntil") instanceof String date&&!date.isBlank())
      value.put("validUntilEpochMillis",java.time.Instant.parse(date).toEpochMilli());
    try {
      return JSON.writeValueAsString(value);
    } catch (Exception e) {
      DataAssetDiagnostics.failure(
          DataAssetMetadata.class,
          "DATA_ASSET_METADATA_ENCODE_FAILURE",
          null,
          "metadata-encode",
          e);
      throw new MSException("数据版本元信息无效");
    }
  }

  static Map<String, Object> decode(String value) {
    if (value == null) return Map.of();
    try {
      var decoded =
          JSON.readValue(
              value, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
      var result = new LinkedHashMap<String, Object>();
      for (String key : List.of("name", "description", "categoryId", "format", "tabularSchema", "reuse", "admissionStatus", "validUntilEpochMillis"))
        if (decoded.containsKey(key)) result.put(key, decoded.get(key));
      return result;
    } catch (Exception e) {
      DataAssetDiagnostics.failure(
          DataAssetMetadata.class,
          "DATA_ASSET_METADATA_DECODE_FAILURE",
          null,
          "metadata-decode",
          e);
      throw new MSException("数据版本元信息暂时无法读取");
    }
  }
}
