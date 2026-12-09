package io.metersphere.agent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.security.AgentFactCipher;
import io.metersphere.agent.security.AgentSensitiveDataSanitizer;
import io.metersphere.agent.security.AgentTokenContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** An index over authoritative execution roots; only missing external-session facts are stored here. */
@Service
public class BusinessReuseRecordService {
  private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(BusinessReuseRecordService.class);
  @jakarta.annotation.Resource private SharedConfigurationService sharedConfigurations;
  @jakarta.annotation.Resource private DataAssetService dataAssets;
  @org.springframework.beans.factory.annotation.Value("${agent.mcp.business-writes-enabled:true}")
  private boolean writesEnabled=true;
  private final JdbcTemplate jdbc;
  private final GlobalAssetAccess global;
  private final AgentBusinessAccess access;
  private final AgentFactCipher cipher;
  private final ExternalExecutorService external;
  private final EvidenceCatalogService evidenceCatalog;
  private final ObjectMapper json = new ObjectMapper();

  public BusinessReuseRecordService(JdbcTemplate jdbc, GlobalAssetAccess global,
      AgentBusinessAccess access, AgentFactCipher cipher, ExternalExecutorService external, EvidenceCatalogService evidenceCatalog) {
    this.jdbc=jdbc; this.global=global; this.access=access; this.cipher=cipher; this.external=external;
    this.evidenceCatalog=evidenceCatalog;
  }

  @Transactional
  public Map<String,Object> save(Map<String,Object> request) {
    try {return saveAuthorized(request);} catch(RuntimeException failure) {
      io.metersphere.agent.security.AgentSafeDiagnostics.failure(LOG,"BUSINESS_REUSE_SAVE_FAILED","SAVE_RECORD",UUID.randomUUID().toString(),failure instanceof BusinessGovernanceException safe?safe.code():"RECORD_SAVE_FAILED",failure);
      throw failure;
    }
  }

  private Map<String,Object> saveAuthorized(Map<String,Object> request) {
    String context=text(request,"sourceProjectId"), type=text(request,"sourceType");
    var scope=global.context(context);
    String source=text(request,"sourceId"), requestId=text(request,"requestId");
    if(source.length()>64||requestId.length()>128||context.length()>64) throw invalid();
    Map<String,Object> facts=source(context,type,source,true);
    if (!Set.of("TASK","SUBMISSION","EXTERNAL_SESSION").contains(type)) throw invalid();
    jdbc.queryForList("SELECT id FROM organization WHERE id=? FOR UPDATE",scope.organizationId());
    String hash=hash(request);
    var replay=jdbc.queryForList("SELECT * FROM business_reuse_operation WHERE organization_id=? AND actor_id=? AND operation='SAVE' AND request_id=?",
        scope.organizationId(),scope.actorId(),requestId);
    if(!replay.isEmpty()) {
      if(!hash.equals(replay.getFirst().get("request_hash"))) throw error("IDEMPOTENCY_CONFLICT","同一请求编号的内容不同");
      authorizeReferenceMetadata(context,read(String.valueOf(load(scope.organizationId(),String.valueOf(replay.getFirst().get("record_id"))).get("refs_json"))));
      return receipt(replay.getFirst());
    }
    String requestedStatus=text(request,"status");
    if (!Set.of("RUNNING","PASS","FAIL","BLOCKED").contains(requestedStatus)) throw invalid();
    if(AgentTokenContext.get()!=null&&!writesEnabled)throw error("MCP_BUSINESS_WRITE_DISABLED","MCP业务写入当前已停用");
    Map<String,Object> refs=new LinkedHashMap<>();
    for(String key:List.of("knowledgeRefs","configRefs","datasetRefs","evidenceRefs"))
      refs.put(key,request.getOrDefault(key,List.of()));
    if(containsSecret(refs)) throw error("RECORD_SECRET_REFERENCE_REQUIRED","配置秘密只能通过版本引用保存");
    validateRefs(scope.organizationId(),context,type,source,refs,optional(request,"recordId")==null);
    Map<String,Object> supplement=new LinkedHashMap<>();
    Set<String> factKeys=Set.of("environment","role","clientVersion","actualInputs","steps",
        "businessOutputs","actualOutcome","errors","attempts","retention","startedAt","endedAt",
        "frozenStepKeys","blockedReason","requiredSupport","recoverySteps");
    for(String key:factKeys) if(request.containsKey(key)) supplement.put(key,request.get(key));
    if (!type.equals("EXTERNAL_SESSION") && !supplement.isEmpty()) throw error("SOURCE_FACTS_IMMUTABLE","原执行事实不能被复用记录覆盖");
    if(type.equals("EXTERNAL_SESSION")) {
      if(containsSecret(supplement)) throw error("RECORD_SECRET_REFERENCE_REQUIRED","执行事实不能包含密码、Token、Cookie或秘密实际值，请使用配置版本引用");
      validateExternal(requestedStatus,refs,supplement);
    }
    else if(!requestedStatus.equals(normalizeStatus(String.valueOf(facts.get("status")))))
      throw error("SOURCE_STATUS_MISMATCH","记录状态必须与原执行结果一致");
    String id=optional(request,"recordId"); long now=System.currentTimeMillis(); int revision;
    String storedFacts=encodeSupplement(supplement);
    if(id==null) {
      if(number(request.getOrDefault("expectedRevision",0))!=0) throw conflict();
      id=UUID.randomUUID().toString(); revision=1;
      jdbc.update("INSERT INTO business_reuse_record(id,organization_id,source_project_id,source_type,source_id,status,revision,refs_json,supplement_json,actor_id,create_time,update_time) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
          id,scope.organizationId(),context,type,source,requestedStatus,revision,write(refs),storedFacts,scope.actorId(),now,now);
      for(var ref:items(refs.get("knowledgeRefs"))) jdbc.update("INSERT INTO business_reuse_knowledge_ref VALUES(?,?,?,?)",id,text(ref,"assetId"),text(ref,"versionId"),text(ref,"branchKey"));
    } else {
      var old=load(scope.organizationId(),id);
      if(!context.equals(old.get("source_project_id")) || !type.equals(old.get("source_type")) || !source.equals(old.get("source_id"))) throw invalid();
      String reason=text(request,"revisionReason");
      if(containsSecret(reason))throw error("RECORD_SECRET_REFERENCE_REQUIRED","修订理由不能包含密码、Token、Cookie或秘密实际值");
      if(!canonical(read(String.valueOf(old.get("refs_json")))).equals(canonical(refs))) throw error("RECORD_REFERENCES_FROZEN","执行时版本引用不能修改");
      int expected=number(request.get("expectedRevision")); revision=expected+1;
      if(number(old.get("revision"))!=expected) throw conflict();
      jdbc.update("INSERT INTO business_reuse_revision(record_id,revision,status,supplement_json,actor_id,reason,create_time) VALUES(?,?,?,?,?,?,?)",id,expected,old.get("status"),old.get("supplement_json"),scope.actorId(),reason,now);
      if(jdbc.update("UPDATE business_reuse_record SET status=?,revision=?,supplement_json=?,update_time=? WHERE id=? AND organization_id=? AND revision=?",
          requestedStatus,revision,storedFacts,now,id,scope.organizationId(),expected)!=1) throw conflict();
    }
    jdbc.update("INSERT INTO business_reuse_operation(organization_id,actor_id,operation,request_id,request_hash,record_id,revision,status) VALUES(?,?,'SAVE',?,?,?,?,?)",
        scope.organizationId(),scope.actorId(),requestId,hash,id,revision,requestedStatus);
    return Map.of("recordId",id,"revision",revision,"status",requestedStatus);
  }

  public Map<String,Object> detail(String context,String id) {
    var scope=global.context(context); var row=load(scope.organizationId(),id);
    String sourceProject=String.valueOf(row.get("source_project_id"));
    global.context(sourceProject);
    String type=String.valueOf(row.get("source_type"));
    Map<String,Object> facts=type.equals("LEGACY_UNATTRIBUTED")?Map.of():source(sourceProject,type,String.valueOf(row.get("source_id")),false);
    if(type.equals("LEGACY_UNATTRIBUTED")) {
      global.authorize(sourceProject,"BUSINESS_ASSET:READ");
      if(!access.userHasPermission(scope.actorId(),sourceProject,"AI_EXECUTION:READ")) throw AgentBusinessAccess.denied();
    }
    Map<String,Object> result=new LinkedHashMap<>();
    result.put("recordId",id); result.put("sourceProjectId",sourceProject); result.put("sourceType",type);
    result.put("sourceId",row.get("source_id")); result.put("status",row.get("status"));
    var storedRefs=read(String.valueOf(row.get("refs_json")));
    authorizeReferenceMetadata(sourceProject,storedRefs);
    result.put("revision",row.get("revision")); result.putAll(storedRefs);
    result.put("facts",facts);
    if(row.get("supplement_json")!=null) result.put("supplement",read(AgentSensitiveDataSanitizer.sanitizeJson(cipher.reveal(String.valueOf(row.get("supplement_json"))))).get("payload"));
    return result;
  }

  public Map<String,Object> sourceFacts(String project,String type,String id) {
    if(!Set.of("TASK","SUBMISSION","EXTERNAL_SESSION").contains(type)||id==null||id.isBlank()||id.length()>64)throw invalid();
    var result=new LinkedHashMap<>(source(project,type,id,false));
    var archive=jdbc.queryForList("SELECT id,state FROM agent_execution_archive WHERE source_type=? AND run_id=?",type,id);
    result.put("archive",archive.isEmpty()?Map.of("state","NOT_READY"):archive.getFirst());
    if(type.equals("EXTERNAL_SESSION")){
      var runs=jdbc.queryForList("SELECT title,previous_session_id,phase,outcome,scope_json,materials_json,result_json FROM agent_run_lifecycle WHERE session_id=?",id);
      if(!runs.isEmpty()){
        var run=runs.getFirst();var facts=new LinkedHashMap<String,Object>();facts.put("title",run.get("title"));facts.put("previousSessionId",run.get("previous_session_id"));facts.put("phase",run.get("phase"));facts.put("outcome",run.get("outcome"));
        try{facts.put("scope",json.readValue(String.valueOf(run.get("scope_json")),Object.class));facts.put("materials",run.get("materials_json")==null?List.of():json.readValue(String.valueOf(run.get("materials_json")),Object.class));}catch(Exception bad){throw invalid();}
        facts.put("results",run.get("result_json")==null?Map.of():read(String.valueOf(run.get("result_json"))));result.put("runFacts",facts);
      }
    }
    var scope=global.context(project);
    var rows=jdbc.queryForList("SELECT id,source_project_id,source_type,source_id,refs_json FROM business_reuse_record WHERE organization_id=? AND source_project_id=? AND source_type=? AND source_id=? ORDER BY create_time DESC,id DESC LIMIT 21",scope.organizationId(),project,type,id);
    result.put("reuseRecords",rows.stream().limit(20).filter(row->metadataVisible(project,scope.actorId(),row)).map(row->Map.of("recordId",row.get("id"))).toList());
    result.put("hasMoreRecords",rows.size()>20);return result;
  }

  public Map<String,Object> list(String context,String assetId,int page,int size) {
    return list(context,assetId,page,size,null);
  }
  public Map<String,Object> list(String context,String assetId,int page,int size,String cursor) {
    return list(context,assetId,page,size,cursor,null,null);
  }
  public Map<String,Object> list(String context,String assetId,int page,int size,String cursor,String sourceType,String sourceId) {
    return list(context,assetId,page,size,cursor,sourceType,sourceId,null,null,null);
  }
  public Map<String,Object> list(String context,String assetId,int page,int size,String cursor,String sourceType,String sourceId,String status,String knowledgeUsage,String keyword) {
    var scope=global.authorize(context,"BUSINESS_ASSET:READ");
    if(page<1||size<1||size>100)throw invalid();
    var args=new ArrayList<Object>(List.of(scope.organizationId()));
    boolean filterAsset=assetId!=null&&!assetId.isBlank();
    if(filterAsset)args.add(assetId);
    String sourceFilter="";
    if(sourceType!=null||sourceId!=null){
      if(sourceType==null||sourceId==null||sourceId.isBlank()||sourceId.length()>64||!Set.of("TASK","SUBMISSION","EXTERNAL_SESSION").contains(sourceType))throw invalid();
      source(context,sourceType,sourceId,false);
      sourceFilter=" AND r.source_project_id=? AND r.source_type=? AND r.source_id=?";args.addAll(List.of(context,sourceType,sourceId));
    }
    String after="";
    if(status!=null&&!status.isBlank()){if(!Set.of("RUNNING","PASS","FAIL","BLOCKED","CANCELED","NOT_EXECUTED").contains(status))throw invalid();sourceFilter+=" AND r.status=?";args.add(status);}
    if(knowledgeUsage!=null&&!knowledgeUsage.isBlank()) {
      if(!Set.of("NONE","REFERENCED").contains(knowledgeUsage))throw invalid();
      sourceFilter+=" AND "+(knowledgeUsage.equals("NONE")?"NOT ":"")+"EXISTS(SELECT 1 FROM business_reuse_knowledge_ref k WHERE k.record_id=r.id)";
    }
    if(keyword!=null&&!keyword.isBlank()) {
      if(keyword.length()>255||io.metersphere.agent.security.BusinessAssetSafety.containsSecret(keyword))throw invalid();
      sourceFilter+=" AND (r.id LIKE ? OR r.source_id LIKE ?)";args.add("%"+keyword+"%");args.add("%"+keyword+"%");
    }
    if(cursor!=null&&!cursor.isBlank()) {
      if(cursor.length()>1024)throw invalid();
      try {var c=read(new String(Base64.getUrlDecoder().decode(cursor),StandardCharsets.UTF_8));
        if(!(c.get("time") instanceof Number n)||!(c.get("id") instanceof String id)||id.length()>64)throw invalid();
        after=" AND (r.create_time<? OR (r.create_time=? AND r.id<?))";args.add(n.longValue());args.add(n.longValue());args.add(id);
      }catch(IllegalArgumentException bad){throw invalid();}
    }
    args.add(size+1);args.add(cursor==null?(long)(page-1)*size:0L);
    var rows=jdbc.queryForList("SELECT r.id,r.source_project_id,r.source_type,r.source_id,r.status,r.revision,r.create_time,r.refs_json FROM business_reuse_record r WHERE r.organization_id=?"+(filterAsset?" AND EXISTS(SELECT 1 FROM business_reuse_knowledge_ref k WHERE k.record_id=r.id AND k.asset_id=?)":"")+sourceFilter+after+" ORDER BY r.create_time DESC,r.id DESC LIMIT ? OFFSET ?",args.toArray());
    boolean more=rows.size()>size;
    var batch=rows.subList(0,Math.min(size,rows.size()));
    List<Map<String,Object>> out=new ArrayList<>();
    for(var row:batch)if(metadataVisible(context,scope.actorId(),row)) {
      var summary=new LinkedHashMap<String,Object>();
      summary.put("recordId",row.get("id"));summary.put("sourceType",row.get("source_type"));summary.put("sourceId",row.get("source_id"));summary.put("sourceProjectId",row.get("source_project_id"));
      summary.put("status",row.get("status"));summary.put("revision",row.get("revision"));summary.put("createdAt",row.get("create_time"));summary.put("countsAsExecution",!"LEGACY_UNATTRIBUTED".equals(row.get("source_type")));
      int count=items(read(String.valueOf(row.get("refs_json"))).get("knowledgeRefs")).size();
      summary.put("knowledgeUsage",Map.of("state",count==0?"NONE":"REFERENCED","referenceCount",count));
      out.add(summary);
    }
    enrichSummaries(out);
    String next="";
    if(more&&!batch.isEmpty()){var last=batch.getLast();next=Base64.getUrlEncoder().withoutPadding().encodeToString(write(Map.of("time",last.get("create_time"),"id",last.get("id"))).getBytes(StandardCharsets.UTF_8));}
    return Map.of("records",out,"total",(long)out.size(),"totalExact",false,"hasMore",more,"nextCursor",next,"summaryScope","CURRENT_BATCH");
  }

  private void enrichSummaries(List<Map<String,Object>> summaries) {
    // Metadata authorization above already checked every source and every immutable reference.
    // Batch by source kind to avoid loading evidence or private fact bodies per record.
    for(String type:List.of("EXTERNAL_SESSION","TASK","SUBMISSION")) {
      var selected=summaries.stream().filter(row->type.equals(row.get("sourceType"))).toList();
      if(selected.isEmpty())continue;
      String marks=String.join(",",Collections.nCopies(selected.size(),"?"));
      Object[] ids=selected.stream().map(row->row.get("sourceId")).toArray();
      String sql=switch(type){
        case "EXTERNAL_SESSION" -> "SELECT session_id AS id,title,result_json FROM agent_run_lifecycle WHERE session_id IN ("+marks+")";
        case "TASK" -> "SELECT a.id,t.name AS title FROM ai_execution_attempt a JOIN ai_execution_task t ON t.id=a.task_id WHERE a.id IN ("+marks+")";
        default -> "SELECT s.id,s.result AS outcome,c.name AS title FROM agent_case_submission s JOIN functional_case c ON c.id=s.case_id AND c.project_id=s.project_id WHERE s.id IN ("+marks+")";
      };
      var metadata=new HashMap<String,Map<String,Object>>();for(var row:jdbc.queryForList(sql,ids))metadata.put(String.valueOf(row.get("id")),row);
      var taskSteps=new HashMap<String,List<Map<String,Object>>>();
      if(type.equals("TASK"))for(var step:jdbc.queryForList("SELECT execution_id,step_id,attempt,status FROM ai_execution_step_result WHERE execution_id IN ("+marks+")",ids))taskSteps.computeIfAbsent(String.valueOf(step.get("execution_id")),key->new ArrayList<>()).add(step);
      for(var summary:selected){
        var row=metadata.get(String.valueOf(summary.get("sourceId")));
        summary.put("title",row==null?type+" · "+summary.get("sourceId"):row.get("title"));
        if(row!=null&&row.get("result_json")!=null)summary.put("resultSummary",AgentRunPresentation.summarize(read(String.valueOf(row.get("result_json"))).get("results")));
        if(type.equals("TASK"))summary.put("resultSummary",AgentRunPresentation.summarize(taskSteps.getOrDefault(String.valueOf(summary.get("sourceId")),List.of())));
        if(type.equals("SUBMISSION")&&row!=null)summary.put("resultSummary",AgentRunPresentation.summarize(List.of(Map.of("result",row.get("outcome")))));
        summary.put("summaryUnit",type.equals("SUBMISSION")?"CASE":"CHECKPOINT");
      }
    }
    if(!summaries.isEmpty()) {
      String marks=String.join(",",Collections.nCopies(summaries.size(),"?"));
      var archive=new HashMap<String,Object>();
      for(var row:jdbc.queryForList("SELECT source_type,run_id,state FROM agent_execution_archive WHERE run_id IN ("+marks+")",summaries.stream().map(row->row.get("sourceId")).toArray()))archive.put(row.get("source_type")+":"+row.get("run_id"),row.get("state"));
      for(var summary:summaries)summary.put("archiveState",archive.getOrDefault(summary.get("sourceType")+":"+summary.get("sourceId"),"NOT_READY"));
    }
  }

  private boolean metadataVisible(String context,String actor,Map<String,Object> row) {
    String project=String.valueOf(row.get("source_project_id")),type=String.valueOf(row.get("source_type")),id=String.valueOf(row.get("source_id"));
    try {
      global.context(project);
      if(!access.userHasPermission(actor,project,type.equals("SUBMISSION")?"FUNCTIONAL_CASE:READ":"AI_EXECUTION:READ"))return false;
      if(type.equals("EXTERNAL_SESSION")) {
        global.authorize(project,"BUSINESS_ASSET:READ");var token=AgentTokenContext.get();
        Long exists=token==null?jdbc.queryForObject("SELECT COUNT(*) FROM external_executor_session WHERE id=? AND project_id=?",Long.class,id,project):jdbc.queryForObject("SELECT COUNT(*) FROM external_executor_session WHERE id=? AND project_id=? AND token_id=? AND actor_id=?",Long.class,id,project,token.getId(),actor);
        if(exists==null||exists!=1)return false;
      }else if(type.equals("TASK")) {
        Long exists=jdbc.queryForObject("SELECT COUNT(*) FROM ai_execution_attempt a JOIN ai_execution_task t ON t.id=a.task_id WHERE a.id=? AND t.project_id=?",Long.class,id,project);if(exists==null||exists!=1)return false;
      }else if(type.equals("SUBMISSION")) {
        Long exists=jdbc.queryForObject("SELECT COUNT(*) FROM agent_case_submission s JOIN functional_case c ON c.id=s.case_id AND c.project_id=s.project_id WHERE s.id=? AND s.project_id=? AND c.deleted=0",Long.class,id,project);if(exists==null||exists!=1)return false;
      }else if(!type.equals("LEGACY_UNATTRIBUTED"))return false;
      authorizeReferenceMetadata(project,read(String.valueOf(row.get("refs_json"))));return true;
    }catch(io.metersphere.sdk.exception.MSException denied){return false;}
  }

  public Map<String,Object> evidence(String context,String recordId,String evidenceId) {
    var d=detail(context,recordId);
    var ref=items(d.get("evidenceRefs")).stream().filter(r->evidenceId.equals(r.get("evidenceId"))).findFirst().orElseThrow(AgentBusinessAccess::denied);
    String type=String.valueOf(d.get("sourceType")), source=String.valueOf(d.get("sourceId"));
    validateEvidence(type,source,evidenceId);
    if(type.equals("EXTERNAL_SESSION")) return new LinkedHashMap<>(external.evidence(String.valueOf(d.get("sourceProjectId")),evidenceId));
    String catalogId=type.equals("SUBMISSION")?"PERSONAL:"+evidenceId:evidenceId;
    var content=evidenceCatalog.content(String.valueOf(d.get("sourceProjectId")),catalogId);
    String contentType=content.inlineImageType();
    return Map.of("evidenceId",evidenceId,"content",Base64.getEncoder().encodeToString(content.bytes()),
        "contentType",contentType==null?"application/octet-stream":contentType,"name",content.name());
  }

  public Map<String,Object> requestStatus(String context,String requestId) {
    var scope=global.context(context);
    var rows=jdbc.queryForList("SELECT * FROM business_reuse_operation WHERE organization_id=? AND actor_id=? AND operation='SAVE' AND request_id=?",scope.organizationId(),scope.actorId(),requestId);
    if(rows.isEmpty()) return Map.of("status","NOT_FOUND");
    detail(context,String.valueOf(rows.getFirst().get("record_id")));
    return receipt(rows.getFirst());
  }

  @Transactional
  public Map<String,Object> saveLegacy(String context,String assetId,String versionId,String sourceHash,String fragments,String requestId) {
    var scope=global.authorize(context,"BUSINESS_ASSET:WRITE");
    global.authorize(context,"BUSINESS_ASSET:READ");
    if(!access.userHasPermission(scope.actorId(),context,"AI_EXECUTION:READ")) throw AgentBusinessAccess.denied();
    Long readers=jdbc.queryForObject("SELECT COUNT(*) FROM business_asset_reader WHERE asset_id=?",Long.class,assetId);
    Long assigned=jdbc.queryForObject("SELECT COUNT(*) FROM business_asset_reader WHERE asset_id=? AND user_id=?",Long.class,assetId,scope.actorId());
    if(readers!=null&&readers>0&&(assigned==null||assigned==0)) throw AgentBusinessAccess.denied();
    if(fragments==null||fragments.isBlank()||fragments.length()>1000000||requestId==null||requestId.isBlank()||requestId.length()>128) throw invalid();
    var versions=jdbc.queryForList("SELECT v.content_hash FROM business_asset_version v JOIN business_asset a ON a.id=v.asset_id WHERE v.id=? AND a.id=? AND a.organization_id=?",versionId,assetId,scope.organizationId());
    if(versions.size()!=1||!sourceHash.equals(versions.getFirst().get("content_hash"))) throw conflict();
    jdbc.queryForList("SELECT id FROM organization WHERE id=? FOR UPDATE",scope.organizationId());
    String hash=hash(Map.of("assetId",assetId,"versionId",versionId,"sourceHash",sourceHash,"fragments",fragments));
    var previous=jdbc.queryForList("SELECT * FROM business_reuse_operation WHERE organization_id=? AND actor_id=? AND operation='LEGACY' AND request_id=?",scope.organizationId(),scope.actorId(),requestId);
    if(!previous.isEmpty()) { if(!hash.equals(previous.getFirst().get("request_hash"))) throw error("IDEMPOTENCY_CONFLICT","同一请求编号的内容不同"); return receipt(previous.getFirst()); }
    if(AgentTokenContext.get()!=null&&!writesEnabled) throw error("MCP_BUSINESS_WRITE_DISABLED","MCP业务写入当前已停用");
    String id=UUID.randomUUID().toString(); long now=System.currentTimeMillis();
    jdbc.update("INSERT INTO business_reuse_record(id,organization_id,source_project_id,source_type,source_id,status,revision,refs_json,supplement_json,actor_id,create_time,update_time) VALUES(?,?,?,'LEGACY_UNATTRIBUTED',NULL,'BLOCKED',1,?,?,?,?,?)",
        id,scope.organizationId(),context,write(Map.of("knowledgeRefs",List.of(Map.of("assetId",assetId,"versionId",versionId)))),encodeSupplement(Map.of("sourceVersionId",versionId,"sourceHash",sourceHash,"fragments",fragments)),scope.actorId(),now,now);
    jdbc.update("INSERT INTO business_reuse_operation VALUES(?,?,'LEGACY',?,?,?,1,'BLOCKED')",scope.organizationId(),scope.actorId(),requestId,hash,id);
    jdbc.update("INSERT INTO business_reuse_knowledge_ref VALUES(?,?,?,'')",id,assetId,versionId);
    return Map.of("recordId",id,"revision",1,"status","BLOCKED");
  }

  public List<Map<String,Object>> supportSummaries(String context,List<String> ids) {
    if(ids==null||ids.size()>100) throw invalid();
    List<Map<String,Object>> out=new ArrayList<>();
    for(String id:ids) out.add(summary(detail(context,id)));
    return out;
  }

  /** Metadata only: knowledge discovery must not decrypt or expand execution facts. */
  public Map<String,Object> knowledgeSummary(String context,String assetId) {
    var scope=global.authorize(context,"BUSINESS_ASSET:READ");
    var page=list(context,assetId,1,100,null);
    var visible=items(page.get("records"));
    long count=visible.stream().filter(r->!"LEGACY_UNATTRIBUTED".equals(r.get("sourceType"))).count();
    boolean evidence=false;int budget=20;
    for(var summary:visible) {
      if(budget<=0||evidence)break;
      if("LEGACY_UNATTRIBUTED".equals(summary.get("sourceType")))continue;
      var metadata=jdbc.queryForList("SELECT source_type,source_id,refs_json FROM business_reuse_record WHERE id=? AND organization_id=?",summary.get("recordId"),scope.organizationId());
      if(metadata.size()!=1)continue;var row=metadata.getFirst();
      for(var ref:items(read(String.valueOf(row.get("refs_json"))).getOrDefault("evidenceRefs",List.of()))) {
        if(budget--<=0)break;
        try {validateEvidence(String.valueOf(row.get("source_type")),String.valueOf(row.get("source_id")),text(ref,"evidenceId"));evidence=true;break;}catch(BusinessGovernanceException missing){/* Unavailable evidence supplies no support. */}
      }
    }
    Object latestStatus=visible.stream().filter(r->!"LEGACY_UNATTRIBUTED".equals(r.get("sourceType"))).map(r->r.get("status")).findFirst().orElse("");
    return Map.of("total",count,"recordCount",count,"latestStatus",latestStatus,"hasVerificationEvidence",evidence,"totalExact",false,"summaryScope","LATEST_100_CANDIDATES","hasMore",page.get("hasMore"));
  }

  private Map<String,Object> source(String project,String type,String id,boolean write) {
    var scope=global.context(project);
    String permission=type.equals("SUBMISSION")?(write?"FUNCTIONAL_CASE:READ+UPDATE":"FUNCTIONAL_CASE:READ"):
        type.equals("TASK")?(write?"AI_EXECUTION:RUN":"AI_EXECUTION:READ"):(write?"BUSINESS_ASSET:WRITE":"BUSINESS_ASSET:READ");
    if(!access.userHasPermission(scope.actorId(),project,permission) && !type.equals("EXTERNAL_SESSION")) throw AgentBusinessAccess.denied();
    if(type.equals("EXTERNAL_SESSION")) {
      if(!access.userHasPermission(scope.actorId(),project,write?"AI_EXECUTION:RUN":"AI_EXECUTION:READ")) throw AgentBusinessAccess.denied();
      global.authorize(project,permission); var rows=jdbc.queryForList("SELECT actor_id,token_id,status FROM external_executor_session WHERE id=? AND project_id=?",id,project);
      if(rows.size()!=1) throw AgentBusinessAccess.denied();
      var token=AgentTokenContext.get();
      if(write && !scope.actorId().equals(rows.getFirst().get("actor_id"))) throw AgentBusinessAccess.denied();
      if(token!=null && (!token.getId().equals(rows.getFirst().get("token_id"))||!token.getUserId().equals(rows.getFirst().get("actor_id")))) throw AgentBusinessAccess.denied();
      return external.monitor(project,id);
    }
    if(type.equals("TASK")) {
      var rows=jdbc.queryForList("SELECT a.id,a.task_id,a.status,a.start_time,a.finish_time FROM ai_execution_attempt a JOIN ai_execution_task t ON t.id=a.task_id WHERE a.id=? AND t.project_id=?",id,project);
      if(rows.size()!=1) throw AgentBusinessAccess.denied();
      var result=new LinkedHashMap<>(BusinessAssetRows.canonical(rows,"id","task_id","status","start_time","finish_time").getFirst());
      var steps=jdbc.queryForList("SELECT step_id,attempt,status,input_snapshot,output_summary,assertion_result,error_code,artifact_ids,started_at,finished_at FROM ai_execution_step_result WHERE execution_id=? ORDER BY create_time",id);
      for(var step:steps) for(String key:List.of("input_snapshot","output_summary","assertion_result"))
        if(step.get(key)!=null) step.put(key,AgentSensitiveDataSanitizer.sanitize(cipher.reveal(String.valueOf(step.get(key)))));
      result.put("steps",BusinessAssetRows.canonical(steps,"step_id","attempt","status","input_snapshot","output_summary","assertion_result","error_code","artifact_ids","started_at","finished_at"));
      return result;
    }
    if(type.equals("SUBMISSION")) {
      var rows=jdbc.queryForList("SELECT s.id,s.result,s.facts,s.case_id FROM agent_case_submission s JOIN functional_case c ON c.id=s.case_id AND c.project_id=s.project_id WHERE s.id=? AND s.project_id=? AND c.deleted=0",id,project);
      if(rows.size()!=1) throw AgentBusinessAccess.denied();
      Map<String,Object> result=new LinkedHashMap<>(); result.put("status",rows.getFirst().get("result"));
      result.put("caseId",rows.getFirst().get("case_id"));
      String sourceFacts=cipher.reveal(String.valueOf(rows.getFirst().get("facts")));
      result.put("facts",read(AgentSensitiveDataSanitizer.sanitizeJson(sourceFacts))); return result;
    }
    throw invalid();
  }

  private void validateRefs(String org,String project,String type,String source,Map<String,Object> refs,boolean creating) {
    authorizeReferenceMetadata(project,refs);
    var knowledge=items(refs.get("knowledgeRefs")); if(knowledge.size()>100) throw invalid();
    Set<String> uniqueKnowledgeRefs=new HashSet<>();
    for(var ref:knowledge) {
      if(!Set.of("assetId","versionId","branchKey").containsAll(ref.keySet())) throw invalid();
      String asset=text(ref,"assetId"),version=text(ref,"versionId"),branch=text(ref,"branchKey");
      if(!uniqueKnowledgeRefs.add(write(List.of(asset,version,branch))))throw invalid();
      var rows=jdbc.queryForList("SELECT v.snapshot_json FROM business_asset_version v JOIN business_asset a ON a.id=v.asset_id WHERE v.id=? AND a.id=? AND a.organization_id=?",version,asset,org);
      if(rows.size()!=1) throw AgentBusinessAccess.denied();
      var snapshot=read(String.valueOf(rows.getFirst().get("snapshot_json")));
      Object k=snapshot.get("knowledge"); if(!(k instanceof Map<?,?> m)||BusinessKnowledgeContract.branches(BusinessKnowledgeService.object(m)).stream().noneMatch(b->branch.equals(b.get("branchKey")))) throw invalid();
    }
    for(var ref:items(refs.get("configRefs"))) {
      if(!Set.of("id","version","purpose").containsAll(ref.keySet())) throw invalid();
      Long count=jdbc.queryForObject("SELECT COUNT(*) FROM shared_configuration c JOIN shared_configuration_version v ON v.configuration_id=c.id WHERE c.id=? AND v.version_no=? AND c.organization_id=?",Long.class,text(ref,"id"),number(ref.get("version")),org);
      if(count==null||count!=1) throw AgentBusinessAccess.denied();
    }
    for(var ref:items(refs.get("datasetRefs"))) {
      if(!Set.of("id","versionId","recordKeys","usageStatus","reuseConditions").containsAll(ref.keySet())) throw invalid();
      var rows=jdbc.queryForList("SELECT v.content_json FROM data_asset_version v JOIN data_asset a ON a.id=v.asset_id WHERE a.id=? AND v.id=? AND a.organization_id=? AND a.deleted=0",text(ref,"id"),text(ref,"versionId"),org);
      if(rows.size()!=1 || !(ref.get("recordKeys") instanceof List<?> keys)||keys.isEmpty()) throw invalid();
      text(ref,"usageStatus"); text(ref,"reuseConditions");
      for(Object key:keys) {
        if(!(key instanceof String s)||s.isBlank()||s.length()>128) throw invalid();
        Long count=jdbc.queryForObject("SELECT COUNT(*) FROM data_asset_record_projection WHERE version_id=? AND record_key=? AND record_index>=0",Long.class,text(ref,"versionId"),s);
        if(count==null||count!=1) throw invalid();
        Long used=jdbc.queryForObject("SELECT COUNT(*) FROM data_asset_record_usage WHERE asset_id=? AND record_key=?",Long.class,text(ref,"id"),s);
        String expected=used!=null&&used>0?"USED":"UNUSED";
        if(creating&&!expected.equals(text(ref,"usageStatus"))) throw error("DATA_USAGE_STATUS_MISMATCH","测试数据使用状态已变化，请重新读取并确认复用条件");
      }
    }
    for(var ref:items(refs.get("evidenceRefs"))) {
      if(!Set.of("sourceType","evidenceId","role","stepKey").containsAll(ref.keySet())) throw invalid();
      if(!type.equals(text(ref,"sourceType"))) throw invalid(); validateEvidence(type,source,text(ref,"evidenceId"));
    }
  }

  private void authorizeReferenceMetadata(String project,Map<String,Object> refs) {
    var scope=global.authorize(project,"BUSINESS_ASSET:READ");
    for(var ref:items(refs.getOrDefault("knowledgeRefs",List.of()))) {
      String asset=text(ref,"assetId"),version=text(ref,"versionId");
      Long allowed=jdbc.queryForObject("SELECT COUNT(*) FROM business_asset a JOIN business_asset_version v ON v.asset_id=a.id WHERE a.id=? AND v.id=? AND a.organization_id=? AND (NOT EXISTS(SELECT 1 FROM business_asset_reader r WHERE r.asset_id=a.id) OR EXISTS(SELECT 1 FROM business_asset_reader r WHERE r.asset_id=a.id AND r.user_id=?))",Long.class,asset,version,scope.organizationId(),scope.actorId());
      if(allowed==null||allowed!=1)throw AgentBusinessAccess.denied();
    }
    for(var ref:items(refs.getOrDefault("configRefs",List.of()))) {
      global.authorize(project,"SHARED_CONFIGURATION:READ");
      String id=text(ref,"id");int version=number(ref.get("version"));
      if(sharedConfigurations.versions(project,id).stream().noneMatch(v->number(v.get("versionNo"))==version)) throw AgentBusinessAccess.denied();
    }
    for(var ref:items(refs.getOrDefault("datasetRefs",List.of()))) {
      global.authorize(project,"TEST_DATA_ASSET:READ");
      String id=text(ref,"id"),version=text(ref,"versionId");
      if(dataAssets.versions(project,id).stream().noneMatch(v->version.equals(v.get("id")))) throw AgentBusinessAccess.denied();
    }
  }

  private void validateEvidence(String type,String source,String evidence) {
    if(evidence.contains(":")||evidence.contains("/")||evidence.length()>64) throw invalid();
    String sql=switch(type) {
      case "EXTERNAL_SESSION" -> "SELECT COUNT(*) FROM external_executor_evidence WHERE id=? AND session_id=?";
      case "SUBMISSION" -> "SELECT COUNT(*) FROM agent_case_submission_evidence WHERE evidence_id=? AND submission_id=?";
      case "TASK" -> "SELECT COUNT(*) FROM ai_execution_artifact WHERE id=? AND execution_id=? AND status='AVAILABLE' AND redacted=1";
      default -> throw invalid();
    };
    Long count=jdbc.queryForObject(sql,Long.class,evidence,source);
    if(count==null||count!=1) throw error("EVIDENCE_NOT_FOUND","证据不存在或不属于原执行");
  }

  private void validateExternal(String status,Map<String,Object> refs,Map<String,Object> facts) {
    Set<String> required=new HashSet<>();
    Map<String,Object> expectedCheckpoints=new HashMap<>();
    boolean composite=items(refs.get("knowledgeRefs")).size()>1;
    for(var ref:items(refs.get("knowledgeRefs"))) {
      var snapshots=jdbc.queryForList("SELECT snapshot_json FROM business_asset_version WHERE id=?",String.class,text(ref,"versionId"));
      if(snapshots.size()!=1) throw invalid();
      var snapshot=read(snapshots.getFirst());
      if(!(snapshot.get("knowledge") instanceof Map<?,?> knowledge)) throw invalid();
      for(var branch:BusinessKnowledgeContract.branches(BusinessKnowledgeService.object(knowledge))) if(text(ref,"branchKey").equals(branch.get("branchKey")))
        for(var step:items(branch.get("steps"))) {
          String identity=composite?write(List.of(text(ref,"assetId"),text(ref,"versionId"),text(ref,"branchKey"),text(step,"stepKey"))):text(step,"stepKey");
          required.add(identity);
          if(step.get("expectedCheckpoint") instanceof String checkpoint&&!checkpoint.isBlank())expectedCheckpoints.put(identity,checkpoint);
        }
    }
    if(items(refs.get("knowledgeRefs")).isEmpty()) {
      if(!(facts.get("frozenStepKeys") instanceof List<?> own)||own.size()>1000)throw invalid();
      for(Object key:own){if(!(key instanceof String s)||s.isBlank()||s.length()>128||!required.add(s))throw invalid();}
    }
    if(!(facts.get("frozenStepKeys") instanceof List<?> frozenKeys)||!new HashSet<>(frozenKeys).equals(required)) throw error("RECORD_STEPS_INCOMPLETE","冻结步骤必须与引用知识分支一致");
    if(!status.equals("RUNNING")) {
      if(!(facts.get("frozenStepKeys") instanceof List<?> frozen)||frozen.isEmpty()) throw invalid();
      var steps=items(facts.get("steps"));
      if(!new HashSet<>(frozen).equals(new HashSet<>(steps.stream().map(s->stepIdentity(s,composite)).toList()))) throw error("RECORD_STEPS_INCOMPLETE","终态记录必须覆盖冻结步骤清单");
      Set<String> attemptsSeen=new HashSet<>();
      for(var step:steps) {
        if(!step.containsKey("expectedSnapshot")||!Set.of("PASS","FAIL","BLOCKED").contains(text(step,"result"))) throw invalid();
        Object expected=step.get("expectedSnapshot");
        if(expected==null||(expected instanceof String s&&s.isBlank())||(expected instanceof Map<?,?> m&&m.isEmpty()))throw invalid();
        String identity=stepIdentity(step,composite);
        if(expectedCheckpoints.containsKey(identity)&&!canonical(expectedCheckpoints.get(identity)).equals(canonical(expected)))throw error("RECORD_EXPECTATION_MISMATCH","实际步骤预期快照必须与固定知识版本中的检查点一致");
        if(!step.containsKey("startedAt")||!step.containsKey("endedAt")||number(step.get("attempt"))<1) throw invalid();
        if(!attemptsSeen.add(stepIdentity(step,composite)+":"+number(step.get("attempt")))) throw invalid();
        if(!(step.get("startedAt") instanceof Number start)||!(step.get("endedAt") instanceof Number end)||end.longValue()<start.longValue()) throw invalid();
        if(status.equals("PASS")&&!"PASS".equals(step.get("result"))) throw error("RECORD_OUTCOME_MISMATCH","通过结论不能包含失败或阻塞步骤");
      }
      if(status.equals("BLOCKED")) {
        for(String key:List.of("blockedReason","requiredSupport","recoverySteps")) text(facts,key);
        if(items(refs.get("evidenceRefs")).isEmpty()||!(facts.get("attempts") instanceof List<?> attempts)||attempts.isEmpty()) throw invalid();
      }
    }
    for(var evidence:items(refs.get("evidenceRefs"))) if(evidence.containsKey("stepKey")&&!required.contains(text(evidence,"stepKey")))throw error("RECORD_EVIDENCE_STEP_MISMATCH","证据步骤必须对应冻结知识步骤");
  }
  private String stepIdentity(Map<String,Object> step,boolean composite) {
    return composite?write(List.of(text(step,"assetId"),text(step,"versionId"),text(step,"branchKey"),text(step,"stepKey"))):text(step,"stepKey");
  }

  private String encodeSupplement(Map<String,Object> facts) {
    if(facts.isEmpty()) return null;
    if(containsSecret(facts))throw error("RECORD_SECRET_REFERENCE_REQUIRED","记录不能包含密码、Token或Cookie实际值，请使用配置版本引用");
    return write(Map.of("payload",facts));
  }

  private boolean containsSecret(Object value) {
    if(io.metersphere.agent.security.BusinessAssetSafety.containsSecret(write(value)))return true;
    if(value instanceof Map<?,?> map) return map.entrySet().stream().anyMatch(entry->
        io.metersphere.agent.security.BusinessAssetSafety.containsSecret(entry.getKey()+":"+entry.getValue())||containsSecret(entry.getValue()));
    if(value instanceof List<?> list)return list.stream().anyMatch(this::containsSecret);
    return false;
  }
  private Map<String,Object> load(String org,String id) {
    var rows=jdbc.queryForList("SELECT * FROM business_reuse_record WHERE id=? AND organization_id=?",id,org);
    if(rows.size()!=1) throw AgentBusinessAccess.denied(); return rows.getFirst();
  }
  private Map<String,Object> summary(Map<String,Object> d) {return Map.of("recordId",d.get("recordId"),"status",d.get("status"),"revision",d.get("revision"),"sourceType",d.get("sourceType"),"countsAsExecution",!"LEGACY_UNATTRIBUTED".equals(d.get("sourceType")));}
  private Map<String,Object> receipt(Map<String,Object> row) {return Map.of("recordId",row.get("record_id"),"revision",row.get("revision"),"status",row.get("status"));}
  private String normalizeStatus(String status) {return switch(status) {case "PASS","PASSED","SUCCESS","SUCCEEDED"->"PASS";case "FAIL","FAILED"->"FAIL";case "CANCELED","EXPIRED","RELEASED","BLOCKED"->"BLOCKED";default->"RUNNING";};}
  private Map<String,Object> read(String value) {try {return json.readValue(value,new TypeReference<>(){});}catch(Exception e){throw invalid();}}
  private String write(Object value) {try{return json.writeValueAsString(value);}catch(Exception e){throw invalid();}}
  private String hash(Object value) {try {Object canonical=json.readValue(write(value),Object.class); return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical(canonical).getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw invalid();}}
  private String canonical(Object value) {if(value instanceof Map<?,?> m){Map<String,Object> sorted=new TreeMap<>();m.forEach((k,v)->sorted.put(String.valueOf(k),v));return "{"+String.join(",",sorted.entrySet().stream().map(e->write(e.getKey())+":"+canonical(e.getValue())).toList())+"}";}if(value instanceof List<?> l)return "["+String.join(",",l.stream().map(this::canonical).toList())+"]";return write(value);}
  @SuppressWarnings("unchecked") private List<Map<String,Object>> items(Object value) {if(!(value instanceof List<?> list)||list.size()>1000||list.stream().anyMatch(v->!(v instanceof Map)))throw invalid();return (List<Map<String,Object>>)value;}
  private String optional(Map<String,Object> map,String key) {Object value=map.get(key);if(value==null)return null;if(!(value instanceof String s)||s.isBlank()||s.length()>128)throw invalid();return s;}
  private String text(Map<String,Object> map,String key) {Object raw=map.get(key);if(!(raw instanceof String value)||value.isBlank()||value.length()>10000)throw invalid();return value;}
  private int number(Object value) {if(!(value instanceof Number n)||n.longValue()<0||n.longValue()>Integer.MAX_VALUE||n.doubleValue()!=n.longValue())throw invalid();return n.intValue();}
  private BusinessGovernanceException invalid() {return error("RECORD_VALIDATION_ERROR","复用记录字段无效或缺失");}
  private BusinessGovernanceException conflict() {return error("VERSION_CONFLICT","记录版本已变化，请读取后重试");}
  private BusinessGovernanceException error(String code,String message) {return new BusinessGovernanceException(code,message);}
}
