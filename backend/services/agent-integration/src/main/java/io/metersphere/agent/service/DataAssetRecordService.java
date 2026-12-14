package io.metersphere.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.sdk.exception.MSException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(rollbackFor = Exception.class)
public class DataAssetRecordService {
  private final JdbcTemplate jdbc;
  private final DataAssetService assets;
  private final GlobalAssetAccess access;
  private final ObjectMapper json = DataAssetJson.mapper();
  public DataAssetRecordService(JdbcTemplate jdbc, DataAssetService assets, GlobalAssetAccess access) {
    this.jdbc=jdbc; this.assets=assets; this.access=access;
  }
  private String prepare(String project,String id,String version) {
    var detail=assets.detail(project,id);
    var current=assets.currentForConsumption(project,id);
    if(!jdbc.queryForList("SELECT asset_id FROM data_asset_source_quarantine WHERE asset_id=? AND restored=0 FOR UPDATE",id).isEmpty())throw new MSException("系统归档不可作为测试数据消费");
    String v=version==null||version.isBlank()?current.get("currentVersionId").toString():version;
    var rows=jdbc.queryForList("SELECT id FROM data_asset_version WHERE id=? AND asset_id=? FOR UPDATE",v,id);
    if(rows.size()!=1) throw new MSException("数据版本不存在");
    String sourceFormat=format(v,Objects.toString(current.get("format"),detail.get("format").toString()));
    Object original="JSON".equals(sourceFormat)?assets.recordContent(project,id,v).get("content"):null;
    if(isArchiveEnvelope(original) && !jdbc.queryForList("SELECT record_key FROM data_asset_record_projection WHERE version_id=? AND record_index=-1 AND record_key='__ready__' FOR UPDATE",v).isEmpty())
      jdbc.update("DELETE FROM data_asset_record_projection WHERE version_id=?",v);
    if(jdbc.queryForList("SELECT content_json FROM data_asset_record_projection WHERE version_id=? AND record_index=-1 FOR UPDATE",v).isEmpty()) {
      Object content=original!=null?original:assets.recordContent(project,id,v).get("content");
      List<Object> records=project(sourceFormat,content);
      if(records.size()>100000)throw new MSException("请选择1至100000条记录");
      List<Object[]> batch=new ArrayList<>();
      Map<String,Integer> occurrences=new HashMap<>();
      var schema=schema(v,sourceFormat,content);
      var headers=DataAssetTabularSchema.headers(sourceFormat,content,schema);
      for(int i=0;i<records.size();i++) {
        String encoded=encode(records.get(i));
        String hash=hash(encoded);
        String key=hash+":"+occurrences.merge(hash,1,Integer::sum);
        if(headers.contains(i))continue;
        batch.add(new Object[]{v,i,key,encoded});
        if(batch.size()==500) { insertProjection(batch);batch.clear(); }
      }
      insertProjection(batch);
      if(isArchiveEnvelope(content)) {
        String legacyContent=encode(content),legacyKey=hash(legacyContent)+":1";
        // A hidden alias keeps pre-upgrade clipboard retries bound to the same immutable version.
        jdbc.update("INSERT INTO data_asset_record_projection(version_id,record_index,record_key,content_json) VALUES(?,-2,?,?)",v,legacyKey,legacyContent);
        var oldUsage=jdbc.queryForList("SELECT used_time,actor_id FROM data_asset_record_usage WHERE asset_id=? AND record_key=?",id,legacyKey);
        if(!oldUsage.isEmpty())jdbc.update("INSERT IGNORE INTO data_asset_record_usage(asset_id,record_key,used_time,actor_id) SELECT ?,p.record_key,?,? FROM data_asset_record_projection p WHERE p.version_id=? AND p.record_index>=0",id,oldUsage.getFirst().get("used_time"),oldUsage.getFirst().get("actor_id"),v);
      }
      jdbc.update("INSERT INTO data_asset_record_projection(version_id,record_index,record_key,content_json) VALUES(?,-1,'__ready_v2__',?)",v,Integer.toString(records.size()-headers.size()));
    }
    return v;
  }
  private Map<String,Object> schema(String version,String format,Object content) {
    String raw=jdbc.queryForObject("SELECT metadata_json FROM data_asset_version WHERE id=? FOR UPDATE",String.class,version);
    return DataAssetTabularSchema.resolve(format,content,DataAssetMetadata.decode(raw).get("tabularSchema"));
  }
  private String format(String version,String fallback) {
    String raw=jdbc.queryForObject("SELECT metadata_json FROM data_asset_version WHERE id=? FOR UPDATE",String.class,version);
    if(raw==null)return fallback;
    Object metadata=decode(raw);
    return metadata instanceof Map<?,?> map&&map.get("format") instanceof String value?value:fallback;
  }
  private void insertProjection(List<Object[]> batch) {
    if(!batch.isEmpty())jdbc.batchUpdate("INSERT INTO data_asset_record_projection(version_id,record_index,record_key,content_json) VALUES(?,?,?,?)",batch);
  }
  static List<Object> project(String format,Object value) {
    List<Object> result=new ArrayList<>();
    if("TXT".equals(format)) {
      var parsed=(Map<?,?>)new DataAssetParser().parse(value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),"CSV");
      result.addAll((List<?>)parsed.get("rows"));
    } else if(Set.of("XLS","XLSX").contains(format)) {
      for(Object sheet:(List<?>)((Map<?,?>)value).get("sheets"))result.addAll((List<?>)((Map<?,?>)sheet).get("rows"));
    } else if("CSV".equals(format))result.addAll((List<?>)((Map<?,?>)value).get("rows"));
    else if(value instanceof Map<?,?> envelope && "AGENT_REPORTED".equals(envelope.get("resultSource"))
        && envelope.get("records") instanceof List<?> records)result.addAll(records);
    else if(value instanceof List<?> list)result.addAll(list);else result.add(value);
    return result;
  }
  static boolean isArchiveEnvelope(Object value) {
    return value instanceof Map<?,?> envelope && "AGENT_REPORTED".equals(envelope.get("resultSource"))
        && envelope.get("records") instanceof List<?>;
  }
  private Object decode(String value){try{return json.readValue(value,Object.class);}catch(Exception e){throw new IllegalStateException("Record decoding failed",e);}}
  private String cell(Object value) {
    String text=value==null?"":value instanceof Map<?,?> map&&map.containsKey("value")?Objects.toString(map.get("value"),""):value.toString();
    return text.isEmpty()||text.indexOf(',')>=0||text.indexOf('，')>=0||text.indexOf('\n')>=0||text.indexOf('\r')>=0||text.indexOf('"')>=0 ? "\""+text.replace("\"","\"\"")+"\"":text;
  }
  private Object canonical(Object value) {
    if(value instanceof Map<?,?> map) {Map<String,Object> sorted=new TreeMap<>();map.forEach((k,v)->sorted.put(k.toString(),canonical(v)));return sorted;}
    if(value instanceof List<?> list)return list.stream().map(this::canonical).toList();
    return value;
  }
  private String encode(Object value) { try {return json.writeValueAsString(canonical(value));} catch(Exception e) {throw new IllegalStateException("Record encoding failed",e);} }
  private static String hash(String value) {try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException("SHA-256 unavailable");}}
  public Map<String,Object> page(String project,String id,String version,int page,int size) {
    if(page<1||size<1||size>100) throw new MSException("记录分页参数无效");
    String v=prepare(project,id,version);
    var rows=jdbc.queryForList("SELECT p.record_key AS recordKey,p.record_index AS recordIndex,p.content_json AS content,u.used_time AS usedTime FROM data_asset_record_projection p LEFT JOIN data_asset_record_usage u ON u.asset_id=? AND u.record_key=p.record_key WHERE p.version_id=? AND p.record_index>=0 ORDER BY p.record_index LIMIT ? OFFSET ? FOR UPDATE",id,v,size,(long)(page-1)*size);
    var tabularSchema=schema(v,format(v,assets.detail(project,id).get("format").toString()),assets.recordContent(project,id,v).get("content"));
    for(var row:rows) {try {row.put("content",json.readValue(row.get("content").toString(),Object.class));}catch(Exception e){throw new IllegalStateException("Record decoding failed",e);} row.put("value",row.get("content")); row.put("fields",DataAssetTabularSchema.fields(row.get("content"),tabularSchema)); row.put("used",row.get("usedTime")!=null);}
    return Map.of("tabularSchema",tabularSchema,"versionId",v,"items",rows,"total",jdbc.queryForObject("SELECT CAST(content_json AS SIGNED) FROM data_asset_record_projection WHERE version_id=? AND record_index=-1 FOR UPDATE",Long.class,v),"page",page,"pageSize",size);
  }
  private List<Map<String,Object>> selected(String v,List<String> keys) {
    if(keys==null||keys.isEmpty()||keys.size()>100000||new HashSet<>(keys).size()!=keys.size()||keys.stream().anyMatch(key->key==null||key.length()>80||!key.matches("[0-9a-f]{64}:[1-9][0-9]{0,5}"))) throw new MSException("请选择1至100000条记录");
    List<Map<String,Object>> result=new ArrayList<>();
    for(int start=0;start<keys.size();start+=500) {
      var chunk=keys.subList(start,Math.min(start+500,keys.size()));List<Object> args=new ArrayList<>();args.add(v);args.addAll(chunk);
      result.addAll(jdbc.queryForList("SELECT record_key,record_index,content_json FROM data_asset_record_projection WHERE version_id=? AND (record_index>=0 OR record_index=-2) AND record_key IN ("+String.join(",",Collections.nCopies(chunk.size(),"?"))+") FOR UPDATE",args.toArray()));
    }
    if(result.size()!=keys.size())throw new MSException("记录不存在或不属于该版本");
    result.sort(Comparator.comparingLong(row->((Number)row.get("record_index")).longValue()));
    return result;
  }
  public Map<String,Object> copy(String project,String id,String version,List<String> keys) {
    var current=assets.currentForConsumption(project,id);
    var qualification=current.get("admissionStatus");
    if("UNAVAILABLE".equals(qualification)||"EXPIRED".equals(qualification))throw new MSException("TEST_DATASET_NOT_AVAILABLE");
    String v=prepare(project,id,version==null||version.isBlank()?current.get("currentVersionId").toString():version);
    var frozen=DataAssetMetadata.decode(jdbc.queryForObject("SELECT metadata_json FROM data_asset_version WHERE id=? FOR UPDATE",String.class,v));
    String frozenState=DataAssetMetadata.reuseState(frozen.get("name"),frozen.get("reuse"));
    if("UNAVAILABLE".equals(frozenState)||"EXPIRED".equals(frozenState))throw new MSException("TEST_DATASET_NOT_AVAILABLE");
    var rows=selected(v,keys);
    String format=format(v,assets.detail(project,id).get("format").toString());
    List<String> lines=new ArrayList<>();long bytes=0;
    for(var row:rows){Object value=decode(row.get("content_json").toString());String line;
      if(!"JSON".equals(format)&&value instanceof List<?> cells)line=String.join(",",cells.stream().map(this::cell).toList());
      else line=value instanceof String text?text:encode(value);
      bytes+=line.getBytes(java.nio.charset.StandardCharsets.UTF_8).length+1;
      if(bytes>DataAssetLimits.MAX_CONTENT_BYTES)throw new MSException("复制内容超出安全容量，请减少选择条目");lines.add(line);
    }
    return Map.of("versionId",v,"content",String.join("\n",lines));
  }
  public Map<String,Object> used(String project,String id,String version,List<String> keys,String requestId) {
    if(requestId==null||requestId.isBlank()||requestId.length()>128)throw new MSException("操作请求标识无效");
    var scope=access.authorize(project,"TEST_DATA_ASSET:READ");
    String v=prepare(project,id,version);
    var rows=selected(v,keys);
    String fingerprint=hash(encode(List.of(id,v,keys)));
    jdbc.update("INSERT IGNORE INTO data_asset_record_request(organization_id,actor_id,request_id,request_hash) VALUES(?,?,?,?)",scope.organizationId(),scope.actorId(),requestId,fingerprint);
    var previous=jdbc.queryForList("SELECT request_hash FROM data_asset_record_request WHERE organization_id=? AND actor_id=? AND request_id=? FOR UPDATE",scope.organizationId(),scope.actorId(),requestId);
    if(!previous.isEmpty()&&!fingerprint.equals(previous.getFirst().get("request_hash")))throw new MSException("操作请求标识已用于其他内容");
    if(rows.stream().anyMatch(row->((Number)row.get("record_index")).intValue()==-2)) {
      var expanded=new LinkedHashMap<String,Map<String,Object>>();
      for(var row:rows)expanded.put(row.get("record_key").toString(),row);
      for(var row:jdbc.queryForList("SELECT record_key FROM data_asset_record_projection WHERE version_id=? AND record_index>=0 FOR UPDATE",v))expanded.put(row.get("record_key").toString(),row);
      rows=new ArrayList<>(expanded.values());
    }
    long now=System.currentTimeMillis();
    for(int start=0;start<rows.size();start+=500){List<Object[]> batch=new ArrayList<>();
      for(var row:rows.subList(start,Math.min(start+500,rows.size())))batch.add(new Object[]{id,row.get("record_key"),now,scope.actorId()});
      jdbc.batchUpdate("INSERT IGNORE INTO data_asset_record_usage(asset_id,record_key,used_time,actor_id) VALUES(?,?,?,?)",batch);
    }
    return Map.of("versionId",v,"used",true,"requestId",requestId);
  }
}
