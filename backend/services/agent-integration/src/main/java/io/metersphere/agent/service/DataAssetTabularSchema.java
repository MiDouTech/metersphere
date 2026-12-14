package io.metersphere.agent.service;

import io.metersphere.sdk.exception.MSException;
import java.util.*;

/** Versioned interpretation only: original values and record identity remain untouched. */
final class DataAssetTabularSchema {
  private DataAssetTabularSchema() {}
  static Map<String,Object> resolve(String format,Object content,Object requested) {
    if(requested!=null && !(requested instanceof Map<?,?>))throw new MSException("字段配置无效");
    Map<?,?> config=requested instanceof Map<?,?> m?m:Map.of();
    if(DataAssetRecordService.isArchiveEnvelope(content)&&config.get("columns") instanceof List<?> oldColumns
        &&oldColumns.stream().anyMatch(entry->entry instanceof Map<?,?> column&&("records".equals(column.get("sourceKey"))||"resultSource".equals(column.get("sourceKey")))))
      config=Map.of("headerMode","NONE");
    if(config.containsKey("columns") && !(config.get("columns") instanceof List<?>))throw new MSException("字段配置无效");
    String mode=Objects.toString(config.get("headerMode"),"NONE");
    if(!Set.of("NONE","FIRST_ROW").contains(mode))throw new MSException("表头模式无效");
    List<Object> rows=DataAssetRecordService.project(format,content);
    List<String> names=new ArrayList<>();
    if(!rows.isEmpty()) {
      Object first=rows.getFirst();
      if(first instanceof Map<?,?> object) {
        if("FIRST_ROW".equals(mode))throw new MSException("JSON对象记录已有字段名，请选择无表头模式");
        LinkedHashSet<String> keys=new LinkedHashSet<>();
        for(Object row:rows) {if(!(row instanceof Map<?,?> map))throw new MSException("JSON记录结构必须一致");map.keySet().forEach(key->keys.add(key.toString()));}
        names.addAll(keys);
      } else if(first instanceof List<?> cells) {
        int width="NONE".equals(mode)?rows.stream().filter(row->row instanceof List<?>).mapToInt(row->((List<?>)row).size()).max().orElse(0):cells.size();
        for(int i=0;i<width;i++)names.add("FIRST_ROW".equals(mode)?Objects.toString(cells.get(i),"").trim():"列"+(i+1));
      } else names.add("值");
    } else if("FIRST_ROW".equals(mode))throw new MSException("空数据不能设置首行为表头");
    if("FIRST_ROW".equals(mode) && (names.stream().anyMatch(String::isBlank)||new HashSet<>(names).size()!=names.size()))throw new MSException("表头字段不能为空或重复");
    List<String> sourceNames=new ArrayList<>(names);
    if(DataAssetRecordService.isArchiveEnvelope(content)&&!(config.get("columns") instanceof List<?> configured&&!configured.isEmpty())) {
      var labels=Map.of("sourceObjectId","来源对象编号","reuseConditions","复用条件","cleanupStatus","清理状态","values","业务数据","name","记录名称","reusePurpose","复用用途","availability","复用资格","verificationStatus","核验状态","validUntil","有效期","recordKey","条目标识");
      for(int index=0;index<names.size();index++)names.set(index,labels.getOrDefault(names.get(index),names.get(index)));
    }
    if(config.get("columns") instanceof List<?> columns && !columns.isEmpty()) {
      if(columns.size()!=names.size())throw new MSException("字段配置数量与数据列数不一致");
      for(int i=0;i<columns.size();i++) {
        if(!(columns.get(i) instanceof Map<?,?> column)||!(column.get("name") instanceof String name))throw new MSException("字段配置无效");
        names.set(i,name.trim());
      }
    }
    if(names.stream().anyMatch(String::isBlank)||new HashSet<>(names).size()!=names.size())throw new MSException("表头字段不能为空或重复");
    if(names.stream().anyMatch(name->name.length()>255))throw new MSException("字段名不能超过255字符");
    if("FIRST_ROW".equals(mode))for(Object row:rows)if(!(row instanceof List<?> list)||list.size()!=names.size())throw new MSException("数据行字段数量与表头不一致");
    List<Map<String,Object>> columns=new ArrayList<>();
    for(int i=0;i<names.size();i++) {
      Map<String,Object> column=new LinkedHashMap<>();column.put("key","column_"+(i+1));column.put("name",names.get(i));column.put("position",i);
      if(!rows.isEmpty()&&rows.getFirst() instanceof Map<?,?>)column.put("sourceKey",sourceNames.get(i));
      columns.add(column);
    }
    Map<String,Object> result=Map.of("headerMode",mode,"columns",columns);
    headers(format,content,result);
    return result;
  }
  static Set<Integer> headers(String format,Object content,Map<String,Object> schema) {
    if(!"FIRST_ROW".equals(schema.get("headerMode")))return Set.of();
    Set<Integer> result=new HashSet<>();
    if(Set.of("XLS","XLSX").contains(format)) {
      int index=0;Object first=null;
      for(Object sheet:(List<?>)((Map<?,?>)content).get("sheets")) {
        List<?> rows=(List<?>)((Map<?,?>)sheet).get("rows");
        if(!rows.isEmpty()) {if(first==null)first=rows.getFirst();else if(!first.equals(rows.getFirst()))throw new MSException("各工作表表头必须一致");result.add(index);}
        index+=rows.size();
      }
    } else result.add(0);
    return result;
  }
  static Map<String,Object> fields(Object value,Map<String,Object> schema) {
    Map<String,Object> result=new LinkedHashMap<>();
    if(value instanceof Map<?,?> object){
      for(Object entry:(List<?>)schema.get("columns")) {Map<?,?> column=(Map<?,?>)entry;Object source=column.get("sourceKey");if(object.containsKey(source))result.put(column.get("name").toString(),object.get(source));}
      return result;
    }
    List<?> values=value instanceof List<?> list?list:Collections.singletonList(value);
    List<?> columns=(List<?>)schema.get("columns");
    for(int i=0;i<values.size();i++)result.put(i<columns.size()?((Map<?,?>)columns.get(i)).get("name").toString():"列"+(i+1),values.get(i));
    return result;
  }
}
