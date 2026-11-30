package io.metersphere.agent.tool;

import io.metersphere.agent.service.*;
import java.util.*;
import java.util.function.Function;
import org.springframework.context.annotation.*;

/** Native schema2 knowledge and independent factual records use the same services as the UI. */
@Configuration
public class BusinessKnowledgeMcpTools {
  @Bean public AgentMcpToolHandler knowledgeGet(BusinessKnowledgeService k,BusinessReuseRecordService records){
    return handler("metersphere.business_asset.knowledge_get",true,"Read pure schema2 knowledge by default. Historical instance inputs are never defaults; reuse records require their own current source permissions.",a->{
      String context=text(a,"sourceProjectId"),asset=text(a,"assetId");
      var result=new LinkedHashMap<>(k.knowledge(context,asset,(String)a.get("versionId")));
      if(Boolean.TRUE.equals(a.get("includeExecutionFacts"))) {
        var page=records.list(context,asset,1,5);List<Map<String,Object>> facts=new ArrayList<>();
        for(Object item:(List<?>)page.get("records")){var row=(Map<?,?>)item;facts.add(records.detail(context,String.valueOf(row.get("recordId"))));}
        result.put("executionRecords",facts);result.put("recordTotal",page.get("total"));result.put("recordTotalExact",page.get("totalExact"));result.put("recordNextCursor",page.get("nextCursor"));result.put("recordHasMore",page.get("hasMore"));
      }
      return result;
    },"assetId");
  }
  @Bean public AgentMcpToolHandler knowledgeValidate(BusinessKnowledgeService k){return handler("metersphere.business_asset.validate",true,"Validate structured knowledge with path errors and advisory instance warnings; stable numeric rules are not deleted.",a->k.validate(body(a)));}
  @Bean public AgentMcpToolHandler knowledgeDraftSave(BusinessKnowledgeService k){return handler("metersphere.business_asset.draft_save",false,"Save an isolated draft with requestId and revision; never changes current knowledge.",a->k.draft(body(a)),"requestId");}
  @Bean public AgentMcpToolHandler knowledgeDraftList(BusinessKnowledgeService k){return handler("metersphere.business_asset.drafts",true,"List the current actor's isolated drafts.",a->k.drafts(text(a,"sourceProjectId"),(String)a.get("assetId")));}
  @Bean public AgentMcpToolHandler knowledgeDraftGet(BusinessKnowledgeService k){return handler("metersphere.business_asset.draft_get",true,"Read an owned draft for explicit editing, not execution context.",a->k.readDraft(text(a,"sourceProjectId"),text(a,"id")),"id");}
  @Bean public AgentMcpToolHandler knowledgeMigrationPreview(KnowledgeMigrationService m){return handler("metersphere.business_asset.migration_preview",true,"Prepare an authorized review-only historical split; no knowledge pointer or execution result is changed.",a->m.preview(body(a)));}
  @Bean public AgentMcpToolHandler knowledgeMigrationCommit(KnowledgeMigrationService m){return handler("metersphere.business_asset.migration_commit",false,"Commit an explicitly reviewed preview/hash with CAS and requestId. Originals retained; per-item state and pause/resume supported.",a->{confirm(a);return m.commit(body(a));},"requestId");}
  @Bean public AgentMcpToolHandler knowledgeMigrationStatus(KnowledgeMigrationService m){return handler("metersphere.business_asset.migration_status",true,"Read migration item state without exposing original facts.",a->m.job(text(a,"sourceProjectId"),text(a,"id")),"id");}
  @Bean public AgentMcpToolHandler knowledgeMigrationControl(KnowledgeMigrationService m){return handler("metersphere.business_asset.migration_control",false,"Pause or resume the next bounded migration batch with current revision and requestId.",a->{confirm(a);return m.control(body(a),text(a,"id"));},"id","requestId");}
  @Bean public AgentMcpToolHandler knowledgeRequestStatus(BusinessKnowledgeService k){return handler("metersphere.business_asset.request_status",true,"Read an actor-owned committed knowledge request receipt before retrying an uncertain write.",a->k.requestStatus(text(a,"sourceProjectId"),text(a,"operation"),text(a,"requestId")),"operation","requestId");}
  @Bean public AgentMcpToolHandler reuseRecordSave(BusinessReuseRecordService r){return handler("metersphere.reuse_record.save",false,"Save a separate record bound to a real TASK/SUBMISSION/EXTERNAL_SESSION. Freeze knowledge/config/data versions; never copy or overwrite original TASK/SUBMISSION facts. Requires confirm, requestId and expectedRevision.",a->{confirm(a);return r.save(body(a));},"requestId");}
  @Bean public AgentMcpToolHandler reuseRecordGet(BusinessReuseRecordService r){return handler("metersphere.reuse_record.get",true,"Read authorized factual records; legacy unattributed fragments never count as real executions.",a->r.detail(text(a,"sourceProjectId"),text(a,"id")),"id");}
  @Bean public AgentMcpToolHandler reuseRecordList(BusinessReuseRecordService r){return handler("metersphere.reuse_record.list",true,"List bounded metadata-only record summaries; follow nextCursor while hasMore=true, including empty authorized batches. total is a batch lower bound when totalExact=false. Current source/reference permissions are rechecked.",a->r.list(text(a,"sourceProjectId"),text(a,"assetId"),number(a,"page",1),number(a,"size",20),(String)a.get("cursor")),"assetId");}
  @Bean public AgentMcpToolHandler reuseRecordEvidenceList(BusinessReuseRecordService r){return handler("metersphere.reuse_record.evidence_list",true,"List this record's real evidence references after current source authorization; URLs are not evidence IDs.",a->r.detail(text(a,"sourceProjectId"),text(a,"id")).getOrDefault("evidenceRefs",List.of()),"id");}
  @Bean public AgentMcpToolHandler reuseRecordEvidence(BusinessReuseRecordService r){return handler("metersphere.reuse_record.evidence",true,"Read original authorized PNG/JPEG record evidence as MCP image content. Not a URL proxy.",a->{
    var value=r.evidence(text(a,"sourceProjectId"),text(a,"id"),text(a,"evidenceId"));
    String mime=String.valueOf(value.get("contentType"));
    if(!Set.of("image/png","image/jpeg").contains(mime))throw new BusinessGovernanceException("EVIDENCE_FORMAT_INVALID","该证据不是可预览的PNG/JPEG图片，请使用来源下载入口");
    return new AgentMcpImageResult(String.valueOf(value.get("content")),mime,Map.of("recordId",a.get("id"),"evidenceId",a.get("evidenceId")));
  },"id","evidenceId");}
  @Bean public AgentMcpToolHandler reuseRecordRequestStatus(BusinessReuseRecordService r){return handler("metersphere.reuse_record.request_status",true,"Query the current actor's record receipt; absence means unknown, not permission to duplicate.",a->r.requestStatus(text(a,"sourceProjectId"),text(a,"requestId")),"requestId");}

  private static AgentMcpToolHandler handler(String name,boolean read,String description,Function<Map<String,Object>,Object> action,String... required) {
    Map<String,Object> fields=new LinkedHashMap<>();
    for(String k:List.of("sourceProjectId","assetId","versionId","id","evidenceId"))fields.put(k,AgentMcpToolSchemas.string(1,64));
    fields.put("cursor",AgentMcpToolSchemas.string(1,512));fields.put("requestId",AgentMcpToolSchemas.requestId());fields.put("operation",AgentMcpToolSchemas.enumString(List.of("DRAFT","PUBLISH","MIGRATION_COMMIT","MIGRATION_PAUSE","MIGRATION_RESUME")));
    fields.put("data",AgentMcpToolSchemas.objectAny());fields.put("confirm",Map.of("type","boolean"));fields.put("includeExecutionFacts",Map.of("type","boolean"));
    for(String k:List.of("page","size"))fields.put(k,Map.of("type","integer","minimum",1,"maximum",k.equals("size")?100:1000000));
    var needed=new ArrayList<>(List.of("sourceProjectId"));needed.addAll(List.of(required));
    var schema=AgentMcpToolSchemas.object(fields,needed);
    return new AgentMcpToolHandler(){
      public String name(){return name;} public String requiredScope(){return "USER_RBAC";}
      public String description(){return description;} public Map<String,Object> inputSchema(){return schema;}
      public Map<String,Object> annotations(){return Map.of("readOnlyHint",read,"destructiveHint",!read,"authorization","USER_RBAC","schemaVersion","2.0");}
      public Object execute(Map<String,Object> args){AgentMcpArgumentValidation.validate(schema,args);return action.apply(args);}
    };
  }
  private static Map<String,Object> body(Map<String,Object> args){
    var out=new LinkedHashMap<String,Object>();
    if(args.get("data") instanceof Map<?,?> raw)raw.forEach((k,v)->out.put(String.valueOf(k),v));
    for(String k:List.of("sourceProjectId","requestId"))if(args.containsKey(k)) {
      if(out.containsKey(k)&&!Objects.equals(out.get(k),args.get(k)))throw AgentBusinessAccess.denied();out.put(k,args.get(k));
    }
    return out;
  }
  private static String text(Map<String,Object> a,String k){if(!(a.get(k) instanceof String s)||s.isBlank())throw new BusinessGovernanceException("KNOWLEDGE_SCHEMA_INVALID","请提供必需标识");return s;}
  private static int number(Map<String,Object> a,String k,int fallback){return a.get(k) instanceof Number n?n.intValue():fallback;}
  private static void confirm(Map<String,Object> a){if(!Boolean.TRUE.equals(a.get("confirm")))throw new BusinessGovernanceException("CONFIRMATION_REQUIRED","请明确确认该写入操作");}
}
