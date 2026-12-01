package io.metersphere.agent.service;

import static io.metersphere.agent.service.BusinessKnowledgeService.*;

import io.metersphere.agent.security.AgentFactCipher;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Review-first migration. Each item commits independently; original versions are never rewritten. */
@Service
public class KnowledgeMigrationService {
  private static final Logger LOG=LoggerFactory.getLogger(KnowledgeMigrationService.class);
  private final JdbcTemplate jdbc;
  private final GlobalAssetAccess global;
  private final BusinessAssetService assets;
  private final BusinessKnowledgeService knowledge;
  private final BusinessReuseRecordService records;
  private final AgentFactCipher cipher;
  private final TransactionTemplate transaction;

  public KnowledgeMigrationService(JdbcTemplate jdbc,GlobalAssetAccess global,BusinessAssetService assets,
      BusinessKnowledgeService knowledge,BusinessReuseRecordService records,AgentFactCipher cipher,PlatformTransactionManager manager) {
    this.jdbc=jdbc;this.global=global;this.assets=assets;this.knowledge=knowledge;this.records=records;this.cipher=cipher;
    transaction=new TransactionTemplate(manager);transaction.setTimeout(30);
  }

  public Map<String,Object> preview(Map<String,Object> request) {
    String context=context(request);var scope=global.authorize(context,BusinessAssetService.WRITE);
    List<String> ids=stringList(request.get("assetIds"));
    if(ids.isEmpty()) ids=assets.list(context,"",false).stream().map(r->String.valueOf(r.get("id"))).limit(21).toList();
    if(ids.size()>20) throw failure("MIGRATION_BATCH_LIMIT","请按资产分批预览，每批最多20份");
    List<Map<String,Object>> items=new ArrayList<>();
    for(String id:ids) {
      var detail=assets.detail(context,id);
      var assetState=jdbc.queryForMap("SELECT current_version_id,revision,archived FROM business_asset WHERE id=?",id);
      String current=Objects.toString(assetState.get("current_version_id"),"");
      var all=knowledge.history(context,id);
      String selected=current.isEmpty()?jdbc.queryForList("SELECT id FROM business_asset_version WHERE asset_id=? ORDER BY version_no DESC LIMIT 1",String.class,id).stream().findFirst().orElse(""):current;
      var version=all.stream().filter(v->selected.equals(v.get("id"))).findFirst().orElse(Map.of());
      if(version.isEmpty()||!Boolean.TRUE.equals(projection(version).get("migrationRequired"))) continue;
      var snapshot=object(version.get("snapshot"));
      String sourceVersion=String.valueOf(version.get("id"));
      String sourceHash=jdbc.queryForObject("SELECT content_hash FROM business_asset_version WHERE id=?",String.class,sourceVersion);
      String sourceProject=Objects.toString(snapshot.get("projectId"),context);
      if(sourceProject.isBlank())sourceProject=context;
      Map<String,Object> item=new LinkedHashMap<>();
      item.put("assetId",id);item.put("sourceVersionId",sourceVersion);item.put("sourceHash",sourceHash);
      item.put("sourceProjectId",sourceProject);item.put("baseVersion",current.isEmpty()?0:version.get("versionNo"));
      item.put("currentPointer",assetState.get("current_version_id"));item.put("assetRevision",assetState.get("revision"));
      item.put("legacyTitle",snapshot.getOrDefault("title","历史业务资产"));
      item.put("legacyMarkdown",object(snapshot.get("document")).getOrDefault("content",""));
      item.put("suggestedKnowledge",suggestion(snapshot));
      item.put("fragments",List.of(Map.of("path","document.content","content",object(snapshot.get("document")).getOrDefault("content",""))));
      item.put("originalSnapshot",snapshot);items.add(item);
    }
    if(io.metersphere.sdk.util.JSON.toJSONString(items).length()>5000000) throw failure("MIGRATION_BATCH_LIMIT","本批原文过大，请选择更少资产预览");
    String id=UUID.randomUUID().toString(),hash=hash(items);long now=System.currentTimeMillis();
    var result=transaction.execute(tx->{
      jdbc.update("INSERT INTO business_knowledge_migration VALUES(?,?,?,?,1,'PREVIEW',?,?,?,?)",id,scope.organizationId(),scope.actorId(),context,hash,io.metersphere.sdk.util.JSON.toJSONString(Map.of("items",items)),now,now);
      return Map.<String,Object>of("previewId",id,"id",id,"revision",1,"state","PREVIEW","items",publicItems(items),"warnings",List.of("建议结构不自动提炼业务结论，请人工填写纯知识并核对事实片段；原版本始终保留"));
    });return result;
  }

  public Map<String,Object> commit(Map<String,Object> request) {
    rejectSensitiveUpload(request);
    String context=context(request),id=text(request,"previewId",64);
    var receipt=transaction.execute(tx->knowledge.operation(context,"MIGRATION_COMMIT",key(request),request,()->{
      var row=load(context,id,true);
      if(!"PREVIEW".equals(row.get("state"))||((Number)row.get("revision")).intValue()!=number(request.get("expectedRevision")))throw conflict();
      var originals=items(plan(row).get("items"));var edited=items(request.get("items"));
      if(edited.size()!=originals.size()||edited.isEmpty())throw failure("MIGRATION_SCHEMA_INVALID","请逐项确认全部预览条目");
      List<Map<String,Object>> approved=new ArrayList<>();Set<String> seen=new HashSet<>();
      for(var input:edited) {
        String version=text(input,"sourceVersionId",64);
        if(!seen.add(version))throw failure("MIGRATION_SCHEMA_INVALID","迁移源版本不可重复");
        var original=originals.stream().filter(x->version.equals(x.get("sourceVersionId"))).findFirst().orElseThrow(AgentBusinessAccess::denied);
        if(!Objects.equals(input.get("sourceHash"),original.get("sourceHash")))throw conflict();
        Map<String,Object> content=object(input.get("knowledge"));BusinessKnowledgeContract.requireValid(content);
        acknowledgeWarnings(content,items(input.get("stableRuleJustifications")));
        Object fragments=input.get("fragments");
        if(io.metersphere.agent.security.BusinessAssetSafety.containsSecret(io.metersphere.sdk.util.JSON.toJSONString(fragments)))throw failure("KNOWLEDGE_SECRET_REJECTED","事实片段不能包含密码、Token或Cookie实际值，请移除后重试");
        if(!(fragments instanceof List<?> f)||f.size()>200||io.metersphere.sdk.util.JSON.toJSONString(fragments).length()>1000000)throw failure("MIGRATION_SCHEMA_INVALID","事实片段须为不超过200项的有界列表");
        for(Object fragment:(List<?>)fragments) {
          var fragmentFields=object(fragment);
          if(!Set.of("path","content").containsAll(fragmentFields.keySet())||fragmentFields.isEmpty())throw failure("MIGRATION_SCHEMA_INVALID","事实片段仅接受path及content");
          text(fragmentFields,"path",255);text(fragmentFields,"content",500000);
        }
        var candidate=new LinkedHashMap<>(original);candidate.put("knowledge",content);candidate.put("fragments",fragments);
        candidate.put("stableRuleJustifications",items(input.get("stableRuleJustifications")));approved.add(candidate);
        jdbc.update("INSERT INTO business_knowledge_migration_item(batch_id,source_version_id,source_hash,state,update_time) VALUES(?,?,?,'PENDING',?)",id,version,input.get("sourceHash"),System.currentTimeMillis());
      }
      jdbc.update("UPDATE business_knowledge_migration SET revision=revision+1,state='RUNNING',plan_json=?,update_time=? WHERE id=?",io.metersphere.sdk.util.JSON.toJSONString(Map.of("items",approved)),System.currentTimeMillis(),id);
      return Map.<String,Object>of("id",id);
    }));
    process(context,String.valueOf(receipt.get("id")));return job(context,id);
  }

  public Map<String,Object> control(Map<String,Object> request,String id) {
    String context=context(request),action=text(request,"action",16);
    if(!Set.of("PAUSE","RESUME").contains(action))throw failure("MIGRATION_SCHEMA_INVALID","请选择暂停或继续");
    transaction.execute(tx->knowledge.operation(context,"MIGRATION_"+action,key(request),request,()->{
      var row=load(context,id,true);
      if(((Number)row.get("revision")).intValue()!=number(request.get("expectedRevision")))throw conflict();
      if(Set.of("DONE","PREVIEW").contains(row.get("state")))throw failure("MIGRATION_STATE_INVALID","该批次当前不能执行此操作");
      jdbc.update("UPDATE business_knowledge_migration SET state=?,revision=revision+1,update_time=? WHERE id=?",action.equals("PAUSE")?"PAUSED":"RUNNING",System.currentTimeMillis(),id);
      if(action.equals("RESUME"))jdbc.update("UPDATE business_knowledge_migration_item SET state='PENDING',error_code=NULL WHERE batch_id=? AND state='FAILED'",id);
      return Map.<String,Object>of("id",id);
    }));
    if(action.equals("RESUME"))process(context,id);
    return job(context,id);
  }

  public Map<String,Object> job(String context,String id) {
    var row=load(context,id,false);
    var items=BusinessAssetRows.canonical(jdbc.queryForList("SELECT source_version_id AS sourceVersionId,state,knowledge_version_id AS knowledgeVersionId,record_id AS recordId,error_code AS errorCode FROM business_knowledge_migration_item WHERE batch_id=? ORDER BY source_version_id",id),"sourceVersionId","state","knowledgeVersionId","recordId","errorCode");
    return Map.of("id",id,"revision",row.get("revision"),"state",row.get("state"),"items",items);
  }

  private void process(String context,String id) {
    for(int i=0;i<5;i++) {
      var row=load(context,id,false);if(!"RUNNING".equals(row.get("state")))return;
      var pending=jdbc.queryForList("SELECT source_version_id FROM business_knowledge_migration_item WHERE batch_id=? AND state='PENDING' ORDER BY source_version_id LIMIT 1",String.class,id);
      if(pending.isEmpty()) {
        transaction.executeWithoutResult(tx->{
          var locked=load(context,id,true);if(!"RUNNING".equals(locked.get("state")))return;
          Long failures=jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_migration_item WHERE batch_id=? AND state='FAILED'",Long.class,id);
          jdbc.update("UPDATE business_knowledge_migration SET state=?,revision=revision+1,update_time=? WHERE id=?",failures!=null&&failures>0?"PARTIAL_FAILED":"DONE",System.currentTimeMillis(),id);
        });return;
      }
      String version=pending.getFirst();
      try {
        transaction.executeWithoutResult(tx->{
          var locked=load(context,id,true);if(!"RUNNING".equals(locked.get("state")))return;
          String state=jdbc.queryForObject("SELECT state FROM business_knowledge_migration_item WHERE batch_id=? AND source_version_id=? FOR UPDATE",String.class,id,version);
          if(!"PENDING".equals(state))return;
          var candidate=items(plan(locked).get("items")).stream().filter(x->version.equals(x.get("sourceVersionId"))).findFirst().orElseThrow(AgentBusinessAccess::denied);
          String asset=String.valueOf(candidate.get("assetId"));
          var current=assets.detail(context,asset);
          var actual=jdbc.queryForMap("SELECT current_version_id,revision,archived FROM business_asset WHERE id=? FOR UPDATE",asset);
          String frozenPointer=Objects.toString(candidate.get("currentPointer"),"");
          if(!frozenPointer.equals(Objects.toString(actual.get("current_version_id"),""))
              ||number(candidate.get("assetRevision"))!=number(actual.get("revision"))
              ||Boolean.TRUE.equals(actual.get("archived"))||Integer.valueOf(1).equals(actual.get("archived")))throw conflict();
          if(frozenPointer.isEmpty()) {
            String latest=jdbc.queryForObject("SELECT id FROM business_asset_version WHERE asset_id=? ORDER BY version_no DESC LIMIT 1",String.class,asset);
            if(!version.equals(latest))throw conflict();
          } else if(!version.equals(frozenPointer))throw conflict();
          String hash=jdbc.queryForObject("SELECT content_hash FROM business_asset_version WHERE id=? AND asset_id=?",String.class,version,asset);
          if(!Objects.equals(hash,candidate.get("sourceHash")))throw conflict();
          String source=Objects.toString(candidate.get("sourceProjectId"),context);
          String fragments=io.metersphere.sdk.util.JSON.toJSONString(Map.of("fragments",candidate.get("fragments"),"originalSnapshot",candidate.get("originalSnapshot")));
          var record=records.saveLegacy(source,asset,version,hash,fragments,"migration-record:"+id+":"+version);
          var publish=new LinkedHashMap<String,Object>();publish.put("schemaVersion","2.0");publish.put("sourceProjectId",context);publish.put("assetId",asset);
          publish.put("baseVersion",candidate.get("baseVersion"));publish.put("knowledge",candidate.get("knowledge"));
          publish.put("stableRuleJustifications",candidate.get("stableRuleJustifications"));
          publish.put("supportRecordIds",List.of(record.get("recordId")));publish.put("changeSummary","历史知识与运行事实分离迁移");
          publish.put("requestId","migration-knowledge:"+id+":"+version);
          // Migration is an explicit authorized historical conversion; never fabricate executor source.
          var published=knowledge.publishMigration(publish);
          jdbc.update("UPDATE business_knowledge_migration_item SET state='DONE',knowledge_version_id=?,record_id=?,error_code=NULL,update_time=? WHERE batch_id=? AND source_version_id=?",published.get("versionId"),record.get("recordId"),System.currentTimeMillis(),id,version);
          jdbc.update("UPDATE business_knowledge_migration SET revision=revision+1,update_time=? WHERE id=?",System.currentTimeMillis(),id);
        });
      } catch(Exception failure) {
        String code=failure instanceof BusinessGovernanceException safe?safe.code():failure instanceof io.metersphere.sdk.exception.MSException?"RESOURCE_ACCESS_DENIED":"MIGRATION_ITEM_FAILED";
        io.metersphere.agent.security.AgentSafeDiagnostics.failure(LOG,"KNOWLEDGE_MIGRATION_ITEM_FAILED","COMMIT_ITEM",UUID.randomUUID().toString(),code,failure);
        transaction.executeWithoutResult(tx->{load(context,id,true);jdbc.update("UPDATE business_knowledge_migration_item SET state='FAILED',error_code=?,update_time=? WHERE batch_id=? AND source_version_id=?",code,System.currentTimeMillis(),id,version);jdbc.update("UPDATE business_knowledge_migration SET revision=revision+1,update_time=? WHERE id=?",System.currentTimeMillis(),id);});
      }
    }
    transaction.executeWithoutResult(tx->{
      var locked=load(context,id,true);if(!"RUNNING".equals(locked.get("state")))return;
      Long pending=jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_migration_item WHERE batch_id=? AND state='PENDING'",Long.class,id);
      if(pending!=null&&pending==0) {
        Long failures=jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_migration_item WHERE batch_id=? AND state='FAILED'",Long.class,id);
        jdbc.update("UPDATE business_knowledge_migration SET state=?,revision=revision+1,update_time=? WHERE id=?",failures!=null&&failures>0?"PARTIAL_FAILED":"DONE",System.currentTimeMillis(),id);
      }
    });
  }

  private Map<String,Object> load(String context,String id,boolean lock) {
    var scope=global.authorize(context,BusinessAssetService.WRITE);
    if(lock)jdbc.queryForList("SELECT id FROM organization WHERE id=? FOR UPDATE",scope.organizationId());
    var rows=jdbc.queryForList("SELECT * FROM business_knowledge_migration WHERE id=? AND organization_id=? AND actor_id=?"+(lock?" FOR UPDATE":""),id,scope.organizationId(),scope.actorId());
    if(rows.size()!=1)throw AgentBusinessAccess.denied();
    // Even a resumed job re-authorizes the raw source versions using today's roles/whitelist.
    for(var item:items(plan(rows.getFirst()).get("items")))knowledge.history(context,String.valueOf(item.get("assetId")));
    return rows.getFirst();
  }
  private Map<String,Object> plan(Map<String,Object> row){return read(cipher.reveal(String.valueOf(row.get("plan_json"))));}
  private static List<Map<String,Object>> publicItems(List<Map<String,Object>> all){return all.stream().map(x->{var c=new LinkedHashMap<>(x);c.remove("originalSnapshot");return (Map<String,Object>)c;}).toList();}
  private static Map<String,Object> suggestion(Map<String,Object> old) {
    var scope=object(old.get("scope"));
    return Map.of("classification",Map.of("platform",scope.getOrDefault("systemKey",""),"module",scope.getOrDefault("moduleKey",""),"page","","function",""),"branches",List.of(Map.of("branchKey","branch-1","purpose","","businessExplanation","","preconditions",List.of(),"parameters",List.of(),"steps",List.of(Map.of("stepKey","step-1","actionTemplate","","inputBindings",List.of(),"expectedCheckpoint","")),"expectedOutcome","","rules",List.of(),"applicability","")));
  }
}
