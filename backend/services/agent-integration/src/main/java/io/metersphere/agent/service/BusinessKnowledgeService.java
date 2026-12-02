package io.metersphere.agent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import io.metersphere.agent.dto.BusinessAssetSubmission;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.security.BusinessAssetSafety;
import io.metersphere.sdk.util.JSON;
import java.util.*;
import java.util.function.Supplier;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public knowledge lifecycle. The existing asset service remains the immutable persistence layer. */
@Service
@Transactional(rollbackFor = Exception.class)
public class BusinessKnowledgeService {
  private final JdbcTemplate jdbc;
  private final BusinessAssetService assets;
  private final GlobalAssetAccess global;
  private final AgentBusinessAccess access;
  @org.springframework.beans.factory.annotation.Value("${agent.mcp.business-writes-enabled:true}")
  private boolean writesEnabled = true;

  public BusinessKnowledgeService(JdbcTemplate jdbc, BusinessAssetService assets,
      GlobalAssetAccess global, AgentBusinessAccess access) {
    this.jdbc=jdbc; this.assets=assets; this.global=global; this.access=access;
  }

  /** Human browser compatibility: legacy assets stay usable without mandatory migration. */
  public List<Map<String,Object>> browserList(String context,String keyword,boolean archived) {
    if(AgentTokenContext.get()!=null)return list(context,keyword,archived);
    return assets.list(context,keyword,archived);
  }
  public Map<String,Object> browserDetail(String context,String id) {
    if(AgentTokenContext.get()!=null)return detail(context,id);
    var result=new LinkedHashMap<>(detail(context,id));result.put("versions",browserVersions(context,id));
    var original=assets.detail(context,id);result.put("audit",read(io.metersphere.agent.security.AgentSensitiveDataSanitizer.sanitizeJson(JSON.toJSONString(Map.of("audit",original.getOrDefault("audit",List.of()))))).get("audit"));return result;
  }
  public List<Map<String,Object>> browserVersions(String context,String id) {
    if(AgentTokenContext.get()!=null)return versions(context,id);
    return assets.versions(context,id).stream().map(version->{
      if(!Boolean.TRUE.equals(projection(version).get("migrationRequired"))) {
        var result=new LinkedHashMap<String,Object>(version);result.put("snapshot",relatedProjection(context,projection(version)));result.remove("actorId");return result;
      }
      var result=read(io.metersphere.agent.security.AgentSensitiveDataSanitizer.sanitizeJson(JSON.toJSONString(version)));
      var snapshot=new LinkedHashMap<>(object(result.get("snapshot")));snapshot.put("projection","LEGACY_COMPATIBILITY");snapshot.put("migrationRequired",true);result.put("snapshot",snapshot);return result;
    }).toList();
  }

  public Map<String,Object> validate(Map<String,Object> request) {
    global.authorize(context(request), BusinessAssetService.WRITE);
    var result=new LinkedHashMap<>(validatePayload(request));
    if(Boolean.TRUE.equals(result.get("valid"))) result.put("renderedMarkdown",BusinessKnowledgeContract.render(object(request.get("knowledge"))));
    return result;
  }

  public List<Map<String,Object>> list(String context, String keyword, boolean archived) {
    var rows=assets.list(context,"",archived);
    List<Map<String,Object>> result=new ArrayList<>();
    for(var row:rows) {
      String version=Objects.toString(row.get("currentVersionId"),"");
      var safe=new LinkedHashMap<>(row);
      var versions=assets.versions(context,String.valueOf(row.get("id")));
      var selected=versions.stream().filter(v->version.equals(v.get("id"))).findFirst().orElse(versions.isEmpty()?Map.of():versions.getFirst());
      var projected=projection(selected);
      if(Boolean.TRUE.equals(projected.get("migrationRequired"))) {
        if(keyword!=null&&!keyword.isBlank()) continue;
        safe.put("title","待整理的历史业务资产");
        for(String k:List.of("systemKey","moduleKey","flowKey")) safe.put(k,"");
        safe.put("pageKeys",List.of()); safe.put("branchCount",0); safe.put("migrationRequired",true);
      } else {
        safe.put("title",projected.get("title"));
        var scope=object(projected.get("scope"));safe.put("systemKey",scope.getOrDefault("systemKey",""));safe.put("moduleKey",scope.getOrDefault("moduleKey",""));safe.put("flowKey",scope.getOrDefault("flowKey",""));safe.put("pageKeys",scope.getOrDefault("pageKeys",List.of()));safe.put("branchCount",BusinessKnowledgeContract.branches(object(projected.get("knowledge"))).size());
        if(keyword!=null&&!keyword.isBlank()&&!JSON.toJSONString(projected).toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT))) continue;
      }
      safe.put("projection","KNOWLEDGE");
      safe.put("schemaVersion",projected.get("schemaVersion"));result.add(safe);
    }
    return result;
  }

  public Map<String,Object> detail(String context,String id) {
    var raw=assets.detail(context,id);
    var safe=new LinkedHashMap<String,Object>();
    for(String field:List.of("id","revision","archived","currentVersionId","restricted"))if(raw.containsKey(field))safe.put(field,raw.get(field));
    List<Map<String,Object>> relations=new ArrayList<>();
    for(var relation:items(raw.get("relations"))) {
      if (visibleAsset(context,String.valueOf(relation.get("sourceId")))
          && visibleAsset(context,String.valueOf(relation.get("targetId")))) {
        relations.add(Map.of("sourceId",relation.get("sourceId"),"targetId",relation.get("targetId"),"relationType",relation.get("relationType")));
      }
    }
    safe.put("relations",relations);
    safe.put("versions",versions(context,id));
    safe.put("audit",items(raw.get("audit")).stream().map(a->{var x=new LinkedHashMap<>(a);x.remove("reason");return x;}).toList());
    safe.put("schemaVersion","3.0"); safe.put("projection","KNOWLEDGE");
    return safe;
  }

  public List<Map<String,Object>> versions(String context,String id) {
    return assets.versions(context,id).stream().map(v->{
      Map<String,Object> out=new LinkedHashMap<>(v); out.put("snapshot",relatedProjection(context,projection(v)));
      // Change summaries belong to the controlled historical audit, not the knowledge channel.
      out.remove("actorId"); return out;
    }).toList();
  }

  public Map<String,Object> knowledge(String context,String id,String versionId) {
    var all=assets.versions(context,id);
    String current=versionId;
    if(current==null||current.isBlank()) current=Objects.toString(assets.detail(context,id).get("currentVersionId"),"");
    final String target=current;
    var found=all.stream().filter(v->target.equals(v.get("id"))).findFirst();
    if(found.isEmpty() && !all.isEmpty() && target.isBlank()) found=Optional.of(all.getFirst());
    var row=found.orElseThrow(AgentBusinessAccess::denied);
    var result=new LinkedHashMap<>(relatedProjection(context,projection(row)));
    result.put("assetId",id);result.put("versionId",row.get("id"));result.put("versionNo",row.get("versionNo"));
    return result;
  }

  /** The sole historical raw-read boundary; caller must possess facts permission too. */
  public List<Map<String,Object>> history(String context,String id) {
    String actor=global.authorize(context,BusinessAssetService.READ).actorId();
    var versions=assets.versions(context,id);
    for(var row:versions) {
      var snapshot=object(row.get("snapshot"));
      String source=Objects.toString(snapshot.get("projectId"),context==null?"":context);
      if(source.isBlank()) source=context==null?"":context;
      if(!access.userHasPermission(actor,source,"AI_EXECUTION:READ")) throw AgentBusinessAccess.denied();
      if(!source.isBlank()&&!global.context(source).organizationId().equals(global.context(context).organizationId())) throw AgentBusinessAccess.denied();
    }
    return versions.stream().map(v->read(io.metersphere.agent.security.AgentSensitiveDataSanitizer.sanitizeJson(JSON.toJSONString(v)))).toList();
  }

  public List<Map<String,Object>> legacyInventory(String context) {
    String actor=global.authorize(context,BusinessAssetService.READ).actorId();
    if(!access.userHasPermission(actor,context,"AI_EXECUTION:READ"))throw AgentBusinessAccess.denied();
    return assets.unassignedLegacy(context).stream().map(v->read(io.metersphere.agent.security.AgentSensitiveDataSanitizer.sanitizeJson(JSON.toJSONString(v)))).toList();
  }
  public Map<String,Object> importLegacy(String context,String legacyId,String requestId) {
    var candidates=legacyInventory(context);
    if(candidates.stream().noneMatch(x->legacyId.equals(x.get("id"))))throw AgentBusinessAccess.denied();
    return operation(context,"IMPORT_LEGACY_DRAFT",requestId,Map.of("legacyId",legacyId),()->{
      // Retired raw material stays quarantined; use the existing import to preserve original versions,
      // then default projection hides its mixed contents until the reviewed migration publishes v2.
      var imported=assets.importUnassignedLegacy(context,legacyId);
      return new LinkedHashMap<>(imported);
    });
  }

  public Map<String,Object> draft(Map<String,Object> request) {
    String context=context(request); var actor=global.authorize(context,BusinessAssetService.WRITE);
    rejectSensitiveUpload(request);rejectExecutionFields(request);if("3.0".equals(request.get("schemaVersion")))documentEnvelope(request);
    return operation(context,"DRAFT",key(request),request,()->{
      var payload=new LinkedHashMap<>(request);
      if(BusinessAssetSafety.containsSecret(JSON.toJSONString(payload))) throw failure("KNOWLEDGE_SECRET_REJECTED","草稿不能包含密码、Token或秘密实际值");
      var validation=validatePayload(request);
      if(items(validation.get("errors")).stream().anyMatch(e->String.valueOf(e.get("code")).contains("SECRET"))) throw failure("KNOWLEDGE_SECRET_REJECTED","知识草稿不能包含秘密实际值");
      String asset=optional(request,"assetId"),id=optional(request,"draftId");
      if(asset!=null) assets.requireReadable(context,asset);
      long now=System.currentTimeMillis(); int revision;
      String schema=Objects.toString(request.get("schemaVersion"),"1.0");
      if(!Set.of("1.0","2.0","3.0").contains(schema)) throw failure("KNOWLEDGE_SCHEMA_INVALID","不支持的知识格式版本");
      if(JSON.toJSONString(payload).length()>1000000) throw failure("KNOWLEDGE_SCHEMA_INVALID","草稿内容过大");
      if(id==null) {
        id=UUID.randomUUID().toString(); revision=1;
        jdbc.update("INSERT INTO business_knowledge_draft(id,organization_id,actor_id,source_project_id,asset_id,schema_version,revision,state,payload_json,create_time,update_time) VALUES(?,?,?,?,?,?,1,'DRAFT',?,?,?)",
            id,actor.organizationId(),actor.actorId(),context,asset,schema,JSON.toJSONString(payload),now,now);
      } else {
        var old=draftRow(context,id); int expected=number(request.get("expectedRevision"));revision=expected+1;
        if(!"DRAFT".equals(old.get("state"))) throw failure("DRAFT_PUBLISHED","该草稿已发布，请基于当前知识新建草稿");
        if(jdbc.update("UPDATE business_knowledge_draft SET asset_id=?,schema_version=?,revision=?,payload_json=?,update_time=? WHERE id=? AND revision=?",
            asset,schema,revision,JSON.toJSONString(payload),now,id,expected)!=1) throw conflict();
      }
      var result=new LinkedHashMap<String,Object>();result.put("draftId",id);result.put("revision",revision);result.put("state","DRAFT");result.put("validation",validation);
      if(!"3.0".equals(schema)) result.put("warning","旧格式仅保存为隔离草稿，请参考原文人工补齐v3业务知识章节后发布");
      return result;
    });
  }

  public List<Map<String,Object>> drafts(String context,String asset) {
    var scope=global.authorize(context,BusinessAssetService.WRITE);
    var rows=BusinessAssetRows.canonical(jdbc.queryForList("SELECT id AS draftId,asset_id AS assetId,schema_version AS schemaVersion,revision,state,update_time AS updateTime,payload_json AS payloadJson FROM business_knowledge_draft WHERE organization_id=? AND actor_id=? AND state='DRAFT' AND (?='' OR asset_id=?) ORDER BY update_time DESC LIMIT 100",
        scope.organizationId(),scope.actorId(),Objects.toString(asset,""),Objects.toString(asset,"")),"draftId","assetId","schemaVersion","revision","state","updateTime","payloadJson");
    return rows.stream().map(row->{Map<String,Object> out=new LinkedHashMap<>(row);var payload=read(String.valueOf(out.remove("payloadJson")));Object candidate=payload.get("title");if(!(candidate instanceof String t)||t.isBlank())candidate=object(payload.get("knowledge")).get("title");String title=candidate instanceof String headline&&!headline.isBlank()?headline:"未命名草稿";title=io.metersphere.agent.security.AgentSensitiveDataSanitizer.sanitize(title);out.put("title",title.substring(0,title.offsetByCodePoints(0,Math.min(255,title.codePointCount(0,title.length())))));return out;}).toList();
  }
  public Map<String,Object> readDraft(String context,String id) {
    var row=draftRow(context,id);var out=new LinkedHashMap<>(read(String.valueOf(row.get("payload_json"))));
    out.put("draftId",id);out.put("revision",row.get("revision"));out.put("state",row.get("state"));return out;
  }
  private Map<String,Object> draftRow(String context,String id) {
    var scope=global.authorize(context,BusinessAssetService.WRITE);
    var rows=jdbc.queryForList("SELECT * FROM business_knowledge_draft WHERE id=? AND organization_id=? AND actor_id=?",id,scope.organizationId(),scope.actorId());
    if(rows.size()!=1) throw AgentBusinessAccess.denied();return rows.getFirst();
  }

  public Map<String,Object> upload(Map<String,Object> request) {
    return "3.0".equals(request.get("schemaVersion"))?publish(request):draft(request);
  }

  public Map<String,Object> publish(Map<String,Object> request) {
    return publishInternal(request,false);
  }
  Map<String,Object> publishMigration(Map<String,Object> request) {
    return publishInternal(request,true);
  }
  private Map<String,Object> publishInternal(Map<String,Object> request,boolean historicalMigration) {
    String context=context(request);global.authorize(context,BusinessAssetService.WRITE);rejectSensitiveUpload(request);documentEnvelope(request);
    return operation(context,historicalMigration?"MIGRATION_PUBLISH":"PUBLISH",key(request),request,()->{
      if(!"3.0".equals(request.get("schemaVersion")))throw failure("KNOWLEDGE_SCHEMA_UPGRADE_REQUIRED","请按v3业务知识章节填写，旧格式可保存为隔离草稿");
      Map<String,Object> knowledge=object(request.get("knowledge"));BusinessKnowledgeContract.requireValid(knowledge);
      if(!BusinessKnowledgeDocument.matches(knowledge))throw failure("KNOWLEDGE_SCHEMA_INVALID","需要v3业务知识正文");
      String title=text(knowledge,"title",255);
      if(request.containsKey("title")&&!title.equals(request.get("title")))throw failure("KNOWLEDGE_SCHEMA_INVALID","业务标题与正文标题不一致");
      String id=optional(request,"assetId");int base=number(request.get("baseVersion"));
      if(id!=null) {
        var detail=assets.detail(context,id);int current=assets.versions(context,id).stream().filter(v->Objects.equals(v.get("id"),detail.get("currentVersionId"))).mapToInt(v->((Number)v.get("versionNo")).intValue()).findFirst().orElse(0);if(current!=base)throw conflict();
      }else if(base!=0)throw conflict();
      String draftId=optional(request,"draftId");
      if(draftId!=null){var row=draftRow(context,draftId);int expected=number(request.containsKey("expectedRevision")?request.get("expectedRevision"):request.get("revision"));if(((Number)row.get("revision")).intValue()!=expected||!"DRAFT".equals(row.get("state")))throw conflict();if(!Objects.equals(optional(row,"asset_id"),id))throw failure("DRAFT_ASSET_MISMATCH","草稿所属资产与发布目标不一致");}
      requireRelated(context,knowledge);
      Map<String,Object> metadata=object(request.get("scope"));
      if(!request.containsKey("scope")&&id!=null){var versions=assets.versions(context,id);String pointer=Objects.toString(assets.detail(context,id).get("currentVersionId"),"");var old=versions.stream().filter(v->pointer.equals(v.get("id"))).findFirst().orElse(versions.isEmpty()?Map.of():versions.getFirst());metadata=object(object(old.get("snapshot")).get("scope"));}
      if(request.containsKey("scope")&&!(request.get("scope") instanceof Map))throw failure("KNOWLEDGE_SCHEMA_INVALID","分类元数据须为对象");
      var pages=metadata.getOrDefault("pageKeys",List.of());if(!(pages instanceof List<?> pageList)||pageList.size()>100||pageList.stream().anyMatch(v->!(v instanceof String x)||x.isBlank()||x.length()>128))throw failure("KNOWLEDGE_SCHEMA_INVALID","页面分类元数据无效");
      var scope=new BusinessAssetSubmission.Scope(scopeText(metadata,"systemKey"),scopeText(metadata,"moduleKey"),stringList(pages),scopeText(metadata,"flowKey"));
      List<BusinessAssetSubmission.Branch> branches=BusinessKnowledgeContract.branches(knowledge).stream().map(v->new BusinessAssetSubmission.Branch(text(v,"branchKey",64),text(v,"purpose",255),"UNCONFIRMED",List.<String>of())).toList();
      BusinessAssetSubmission.Source source=null;if(request.get("source") instanceof Map<?,?> raw){var v=object(raw);source=new BusinessAssetSubmission.Source(text(v,"taskId",64),text(v,"executorId",64));}
      String reason=Objects.toString(request.get("changeSummary"),"发布业务知识正文");if(reason.isBlank()||reason.length()>1000||BusinessAssetSafety.containsSecret(reason))throw failure("KNOWLEDGE_SCHEMA_INVALID","请填写不含秘密的变更摘要，最多1000字");
      var normalized=new BusinessAssetSubmission(context,"1.0",id==null?"CREATE":"UPDATE",id,base,"knowledge:"+DigestUtils.sha256Hex(key(request)),scope,title,new BusinessAssetSubmission.Document("markdown",BusinessKnowledgeContract.render(knowledge)),branches,reason,source);
      var result=assets.submitDocument(normalized,historicalMigration);if(!"CURRENT".equals(result.get("status")))throw conflict();
      var snapshot=read(JSON.toJSONString(normalized));snapshot.put("schemaVersion","3.0");snapshot.put("knowledge",knowledge);snapshot.remove("source");snapshot.remove("branches");
      String hash=hash(knowledge),version=String.valueOf(result.get("versionId")),json=JSON.toJSONString(snapshot);
      jdbc.update("UPDATE business_asset_version SET snapshot_json=?,content_hash=?,schema_version='3.0',publication_state='PUBLISHED',knowledge_hash=? WHERE id=?",json,DigestUtils.sha256Hex(json),hash,version);
      if(draftId!=null)jdbc.update("UPDATE business_knowledge_draft SET state='PUBLISHED',published_version_id=?,revision=revision+1,update_time=? WHERE id=?",version,System.currentTimeMillis(),draftId);
      var out=new LinkedHashMap<>(result);out.put("schemaVersion","3.0");out.put("projection","KNOWLEDGE");out.put("knowledgeHash",hash);return out;
    });
  }
  private static Map<String,Object> validatePayload(Map<String,Object> request){var k=object(request.get("knowledge"));return "3.0".equals(request.get("schemaVersion"))?BusinessKnowledgeDocument.validate(k):BusinessKnowledgeContract.validate(k);}
  private static String scopeText(Map<String,Object> metadata,String key){Object v=metadata.getOrDefault(key,"");if(!(v instanceof String text)||text.length()>128)throw failure("KNOWLEDGE_SCHEMA_INVALID","分类元数据无效");return text;}
  private static void rejectExecutionFields(Object value){
    Set<String> forbidden=Set.of("supportRecordIds","supportSummaries","reuseRecordCount","recentVerification","executionRecords","actualInputs","businessOutputs","actualOutcome","includeExecutionFacts");
    if(value instanceof Map<?,?> map){for(var entry:map.entrySet()){if(forbidden.contains(Objects.toString(entry.getKey(),"")))throw failure("KNOWLEDGE_SCHEMA_INVALID","业务知识不接受执行记录，请使用独立复用记录");rejectExecutionFields(entry.getValue());}}
    else if(value instanceof List<?> list)for(Object item:list)rejectExecutionFields(item);
  }
  private static void documentEnvelope(Map<String,Object> request){
    Set<String> fields=Set.of("sourceProjectId","projectId","schemaVersion","knowledge","title","scope","baseVersion","assetId","requestId","idempotencyKey","draftId","expectedRevision","revision","changeSummary","source","operation","stableRuleJustifications");
    for(String key:request.keySet())if(!fields.contains(key))throw failure("KNOWLEDGE_SCHEMA_INVALID","业务知识请求不接受执行记录或未知字段");
  }
  private void requireRelated(String context,Map<String,Object> knowledge){for(var ref:items(knowledge.get("relatedProcesses"))){String id=text(ref,"assetId",64);assets.requireReadable(context,id);if(ref.containsKey("versionId")&&assets.versions(context,id).stream().noneMatch(v->Objects.equals(v.get("id"),ref.get("versionId"))))throw AgentBusinessAccess.denied();}}
  private boolean visibleAsset(String context,String id) {
    var viewer=global.context(context);
    Integer visible=jdbc.queryForObject("SELECT COUNT(*) FROM business_asset a WHERE a.id=? AND a.organization_id=? AND (NOT EXISTS(SELECT 1 FROM business_asset_reader r WHERE r.asset_id=a.id) OR EXISTS(SELECT 1 FROM business_asset_reader r WHERE r.asset_id=a.id AND r.user_id=?))",Integer.class,id,viewer.organizationId(),viewer.actorId());
    return visible!=null && visible==1;
  }
  private Map<String,Object> relatedProjection(String context,Map<String,Object> projection){
    var out=new LinkedHashMap<String,Object>(projection);List<Map<String,Object>> links=new ArrayList<>();
    for(var ref:items(object(projection.get("knowledge")).get("relatedProcesses"))){var link=new LinkedHashMap<String,Object>();link.put("assetId",ref.get("assetId"));if(ref.containsKey("versionId"))link.put("versionId",ref.get("versionId"));
      try{String id=text(ref,"assetId",64);var viewer=global.context(context);Integer visible=jdbc.queryForObject("SELECT COUNT(*) FROM business_asset a WHERE a.id=? AND a.organization_id=? AND (NOT EXISTS(SELECT 1 FROM business_asset_reader r WHERE r.asset_id=a.id) OR EXISTS(SELECT 1 FROM business_asset_reader r WHERE r.asset_id=a.id AND r.user_id=?))",Integer.class,id,viewer.organizationId(),viewer.actorId());if(visible==null||visible!=1)throw AgentBusinessAccess.denied();var detail=assets.detail(context,id);var versions=assets.versions(context,id);String version=Objects.toString(ref.getOrDefault("versionId",detail.get("currentVersionId")),"");var selected=versions.stream().filter(v->version.equals(v.get("id"))).findFirst();if(selected.isEmpty()&&!ref.containsKey("versionId")&&version.isBlank()&&!versions.isEmpty())selected=Optional.of(versions.getFirst());if(selected.isEmpty())throw AgentBusinessAccess.denied();String title=Objects.toString(object(selected.get().get("snapshot")).get("title"),id);link.put("title",io.metersphere.agent.security.AgentSensitiveDataSanitizer.sanitize(title));link.put("available",true);link.put("archived",detail.getOrDefault("archived",false));}catch(io.metersphere.sdk.exception.MSException denied){link.put("available",false);}links.add(link);
    }
    out.put("relatedProcessLinks",links);return out;
  }

  public void browserSelect(String context,String assetId,String version,int revision,String reason) {
    if(AgentTokenContext.get()!=null){select(context,assetId,version,revision,reason);return;}
    assets.select(context,assetId,version,revision,reason);
  }

  public void select(String context,String assetId,String version,int revision,String reason) {
    var selected=assets.versions(context,assetId).stream().filter(v->version.equals(v.get("id"))).findFirst().orElseThrow(AgentBusinessAccess::denied);
    if(Boolean.TRUE.equals(projection(selected).get("migrationRequired"))) throw failure("KNOWLEDGE_SCHEMA_UPGRADE_REQUIRED","历史混存版本须先迁移，不能设为默认知识");
    assets.select(context,assetId,version,revision,reason);
  }

  public Map<String,Object> requestStatus(String context,String operation,String key) {
    var scope=global.authorize(context,BusinessAssetService.WRITE);
    var rows=jdbc.queryForList("SELECT response_json FROM business_knowledge_operation WHERE organization_id=? AND actor_id=? AND operation=? AND request_id=?",scope.organizationId(),scope.actorId(),operation,key);
    if(rows.isEmpty()) return Map.of("status","NOT_FOUND"); var result=read(String.valueOf(rows.getFirst().get("response_json"))); if(result.get("assetId") instanceof String asset) assets.requireReadable(context,asset); if(result.get("draftId") instanceof String draft) draftRow(context,draft); return result;
  }
  Map<String,Object> operation(String context,String operation,String key,Object arguments,Supplier<Map<String,Object>> action) {
    var scope=global.authorize(context,BusinessAssetService.WRITE);
    if(key==null||!key.matches("[A-Za-z0-9_.:-]{1,128}")) throw failure("IDEMPOTENCY_KEY_REQUIRED","请提供稳定的请求编号");
    jdbc.queryForList("SELECT id FROM organization WHERE id=? FOR UPDATE",scope.organizationId());
    String hash=hash(arguments);
    var prior=jdbc.queryForList("SELECT request_hash,response_json FROM business_knowledge_operation WHERE organization_id=? AND actor_id=? AND operation=? AND request_id=?",scope.organizationId(),scope.actorId(),operation,key);
    if(!prior.isEmpty()) {
      if(!hash.equals(prior.getFirst().get("request_hash"))) throw failure("IDEMPOTENCY_CONFLICT","同一请求编号的内容不同，请使用新的请求编号");
      // Resource-level readers below still authorize returned referenced objects on subsequent GET.
      var result=read(String.valueOf(prior.getFirst().get("response_json")));
      if(result.get("assetId") instanceof String asset)assets.requireReadable(context,asset);
      if(result.get("draftId") instanceof String draft)draftRow(context,draft);
      return result;
    }
    guardWrite();var result=action.get();
    jdbc.update("INSERT INTO business_knowledge_operation VALUES(?,?,?,?,?,?,?)",scope.organizationId(),scope.actorId(),operation,key,hash,JSON.toJSONString(result),System.currentTimeMillis());return result;
  }
  static void rejectSensitiveUpload(Map<String,Object> request) {
    var path=BusinessAssetSafety.secretPath(request);
    if(path.isPresent())throw new BusinessGovernanceException("KNOWLEDGE_SECRET_REJECTED","业务资产不能上传密码、Token、Cookie或密钥实际值，请移除并使用配置引用").atField(path.get());
  }
  private void guardWrite(){if(AgentTokenContext.get()!=null&&!writesEnabled)throw failure("MCP_BUSINESS_WRITE_DISABLED","MCP业务写入当前已停用");}

  static Map<String,Object> projection(Map<String,Object> row) {
    Map<String,Object> raw=object(row.get("snapshot"));var projected=new LinkedHashMap<>(BusinessKnowledgeContract.project(raw));var knowledge=object(projected.get("knowledge"));boolean document=BusinessKnowledgeDocument.matches(knowledge);
    var classification=object(knowledge.get("classification"));String fallback=String.join(" → ",List.of(Objects.toString(classification.get("platform"),""),Objects.toString(classification.get("module"),""),Objects.toString(classification.get("page"),""),Objects.toString(classification.get("function"),"")));
    String title=Boolean.TRUE.equals(projected.get("migrationRequired"))?"待整理的历史业务资产":Objects.toString(document?knowledge.get("title"):raw.getOrDefault("title",fallback),fallback);projected.put("title",title);
    projected.put("document",Map.of("format","markdown","content",Objects.toString(projected.get("renderedMarkdown"),"该历史版本可在人工业务资产页面查看原文。")));
    projected.put("branches",BusinessKnowledgeContract.branches(knowledge).stream().map(v->Map.of("branchKey",v.get("branchKey"),"title",v.get("purpose"),"understandingStatus","UNCONFIRMED","evidenceRefs",List.of())).toList());
    projected.put("scope",document?object(raw.get("scope")):Map.of("systemKey",Objects.toString(classification.get("platform"),""),"moduleKey",Objects.toString(classification.get("module"),""),"flowKey",Objects.toString(classification.get("function"),""),"pageKeys",classification.isEmpty()?List.of():List.of(classification.get("page"))));return projected;
  }
  static void acknowledgeWarnings(Map<String,Object> knowledge,List<Map<String,Object>> justifications) {
    for(var warning:items(BusinessKnowledgeContract.validate(knowledge).get("warnings"))) {
      boolean explained=justifications.stream().anyMatch(j->Objects.equals(j.get("path"),warning.get("path"))&&j.get("reason") instanceof String s&&!s.isBlank()&&s.length()<=1000&&!BusinessAssetSafety.containsSecret(s));
      if(!explained) throw failure("INSTANCE_DATA_SUSPECTED","存在疑似实例值，请移至记录或逐项说明其为稳定规则后发布");
    }
  }
  static String context(Map<String,Object> r){String a=Objects.toString(r.get("sourceProjectId"),Objects.toString(r.get("projectId"),""));if(r.containsKey("sourceProjectId")&&r.containsKey("projectId")&&!a.equals(Objects.toString(r.get("projectId"),"")))throw failure("KNOWLEDGE_SCHEMA_INVALID","项目上下文不一致");if(a.length()>64)throw AgentBusinessAccess.denied();return a;}
  static String key(Map<String,Object> r){return Objects.toString(r.get("requestId"),Objects.toString(r.get("idempotencyKey"),""));}
  static String optional(Map<String,Object> r,String k){Object o=r.get(k);if(o==null||"".equals(o))return null;if(!(o instanceof String s)||s.length()>64)throw failure("KNOWLEDGE_SCHEMA_INVALID","标识格式不正确");return s;}
  static String text(Map<String,Object> r,String k,int max){if(!(r.get(k) instanceof String s)||s.isBlank()||s.length()>max)throw failure("KNOWLEDGE_SCHEMA_INVALID","请检查必填文本及长度");return s;}
  static int number(Object o){if(!(o instanceof Number n)||n.longValue()!=n.doubleValue()||n.longValue()<0||n.longValue()>Integer.MAX_VALUE)throw failure("KNOWLEDGE_SCHEMA_INVALID","版本编号必须为非负整数");return n.intValue();}
  @SuppressWarnings("unchecked") static Map<String,Object> object(Object o){return o instanceof Map<?,?> m?(Map<String,Object>)m:Map.of();}
  static List<Map<String,Object>> items(Object o){if(!(o instanceof List<?> l))return List.of();return l.stream().filter(Map.class::isInstance).map(BusinessKnowledgeService::object).toList();}
  static List<String> stringList(Object o){if(o==null)return List.of();if(!(o instanceof List<?> l)||l.size()>100||l.stream().anyMatch(x->!(x instanceof String s)||s.isBlank()||s.length()>64))throw failure("KNOWLEDGE_SCHEMA_INVALID","引用标识列表无效");return l.stream().map(String.class::cast).distinct().toList();}
  static Map<String,Object> read(String s){return JSON.parseObject(s,new TypeReference<Map<String,Object>>(){});}
  static String hash(Object o){return DigestUtils.sha256Hex(JSON.toJSONString(canonical(o)));}
  private static Object canonical(Object o){if(o instanceof Map<?,?> m){var out=new TreeMap<String,Object>();m.forEach((k,v)->out.put(String.valueOf(k),canonical(v)));return out;}if(o instanceof List<?> l)return l.stream().map(BusinessKnowledgeService::canonical).toList();return o;}
  static BusinessGovernanceException conflict(){return failure("VERSION_CONFLICT","版本已变化，请保留当前输入，读取最新版本并合并后重试");}
  static BusinessGovernanceException failure(String c,String m){return new BusinessGovernanceException(c,m);}
}
