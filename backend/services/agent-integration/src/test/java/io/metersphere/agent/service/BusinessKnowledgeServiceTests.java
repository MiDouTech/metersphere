package io.metersphere.agent.service;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
class BusinessKnowledgeServiceTests extends BusinessAssetServiceTests {
 BusinessKnowledgeService knowledge; GlobalAssetAccess global;AgentBusinessAccess permissions;BusinessReuseRecordService records;
 @BeforeEach void knowledgeSetup() throws Exception {
  Path root=Path.of("").toAbsolutePath();while(!Files.exists(root.resolve("backend/framework/domain")))root=root.getParent();
  for(String file:List.of("V3.7.2_169__business_knowledge_separation.sql","V3.7.2_170__business_reuse_records.sql"))for(String sql:Files.readString(root.resolve("backend/framework/domain/src/main/resources/migration/3.7.2/ddl/"+file)).split(";"))if(!sql.isBlank())jdbc.execute(sql);
  global=mock(GlobalAssetAccess.class);when(global.authorize(any(),anyString())).thenReturn(new GlobalAssetAccess.Scope("org","actor"));when(global.context(any())).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
  permissions=mock(AgentBusinessAccess.class);when(permissions.userHasPermission(anyString(),anyString(),anyString())).thenReturn(true);
  records=mock(BusinessReuseRecordService.class);when(records.list(anyString(),anyString(),anyInt(),anyInt())).thenReturn(Map.of("total",0,"records",List.of()));when(records.supportSummaries(anyString(),anyList())).thenReturn(List.of());
  knowledge=BusinessAssetTransactionProxy.wrap(new BusinessKnowledgeService(jdbc,service,global,permissions,records),jdbc);
 }
 Map<String,Object> publishRequest(String key){return new LinkedHashMap<>(Map.of("sourceProjectId","p","schemaVersion","2.0","baseVersion",0,"requestId",key,"knowledge",BusinessKnowledgeContractTests.fixture()));}
 @Test void legacyUploadIsOnlyDraft(){var seed=service.submit(request("seed",null,0,"OLD_MARKER"));var before=service.detail("p",(String)seed.get("assetId")).get("currentVersionId");var r=knowledge.upload(new LinkedHashMap<>(Map.of("sourceProjectId","p","schemaVersion","1.0","requestId","legacy","assetId",seed.get("assetId"),"document",Map.of("content","OLD_MARKER"))));assertEquals("DRAFT",r.get("state"));assertEquals(before,service.detail("p",(String)seed.get("assetId")).get("currentVersionId"));}
 @Test void publishReplayConflictAndReadback(){var r=publishRequest("publish");var created=knowledge.publish(r);assertEquals(created,knowledge.publish(r));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_asset_version",Integer.class));String id=(String)created.get("assetId");assertEquals("KNOWLEDGE",knowledge.knowledge("p",id,null).get("projection"));var conflict=new LinkedHashMap<>(r);conflict.put("changeSummary","changed");assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(BusinessGovernanceException.class,()->knowledge.publish(conflict)).code());var stale=publishRequest("stale");stale.put("assetId",id);assertEquals("VERSION_CONFLICT",assertThrows(BusinessGovernanceException.class,()->knowledge.publish(stale)).code());}
 @Test void draftCasRejectsStaleAndPreservesRevision(){var r=publishRequest("draft");var first=knowledge.draft(r);r.put("draftId",first.get("draftId"));r.put("expectedRevision",0);r.put("requestId","stale-draft");assertThrows(BusinessGovernanceException.class,()->knowledge.draft(r));assertEquals(1,((Number)knowledge.readDraft("p",(String)first.get("draftId")).get("revision")).intValue());}
 @Test void defaultChannelsHideOldMarkersAndHistoryRequiresFactsPermission(){var seed=service.submit(request("seed",null,0,"OLD_MARKER"));String id=(String)seed.get("assetId");for(Object out:List.of(knowledge.list("p","",false),knowledge.detail("p",id),knowledge.versions("p",id),knowledge.knowledge("p",id,null)))assertFalse(out.toString().contains("OLD_MARKER"));when(permissions.userHasPermission("actor","p","AI_EXECUTION:READ")).thenReturn(false);assertThrows(RuntimeException.class,()->knowledge.history("p",id));}
 @Test void controlledHistoryRedactsLegacySecretsWithoutRewritingOriginal(){
 var seed=service.submit(request("redaction-seed",null,0,"original"));String id=(String)seed.get("assetId");String version=(String)seed.get("versionId");
 var original=BusinessKnowledgeService.read(jdbc.queryForObject("SELECT snapshot_json FROM business_asset_version WHERE id=?",String.class,version));original.put("password","HISTORY_PRIVATE_VALUE");original.put("document",Map.of("format","markdown","content","token=RAW_PRIVATE_TOKEN"));
 jdbc.update("UPDATE business_asset_version SET snapshot_json=? WHERE id=?",io.metersphere.sdk.util.JSON.toJSONString(original),version);
 String history=knowledge.history("p",id).toString();assertFalse(history.contains("HISTORY_PRIVATE_VALUE"));assertFalse(history.contains("RAW_PRIVATE_TOKEN"));assertTrue(jdbc.queryForObject("SELECT snapshot_json FROM business_asset_version WHERE id=?",String.class,version).contains("HISTORY_PRIVATE_VALUE"));
 }
 @Test void publishedReceiptReplayRechecksResourceReadAccess(){var r=publishRequest("receipt-authorize");var created=knowledge.publish(r);doThrow(AgentBusinessAccess.denied()).when(target).requireReadable("p",(String)created.get("assetId"));assertThrows(RuntimeException.class,()->knowledge.publish(r));assertThrows(RuntimeException.class,()->knowledge.requestStatus("p","PUBLISH","receipt-authorize"));}
 @Test void projectRelationsRetainOnlyCurrentlyReadableAssets(){
   var created=knowledge.publish(publishRequest("relation"));String id=(String)created.get("assetId");
   jdbc.update("INSERT INTO business_asset_relation(project_id,source_id,target_id,relation_type,create_time) VALUES('p',?,?,'RELATED',1)",id,id);
   jdbc.update("INSERT INTO business_asset_relation(project_id,source_id,target_id,relation_type,create_time) VALUES('p',?,'inaccessible-asset','RELATED',1)",id);
   var relations=BusinessKnowledgeService.items(knowledge.detail("p",id).get("relations"));
   assertEquals(1,relations.size());assertEquals(id,relations.getFirst().get("targetId"));
 }
 @Test void publishedSnapshotHashMatchesImmutableStoredPayload(){
   var created=knowledge.publish(publishRequest("snapshot-hash"));var row=jdbc.queryForMap("SELECT snapshot_json,content_hash FROM business_asset_version WHERE id=?",created.get("versionId"));
   assertEquals(org.apache.commons.codec.digest.DigestUtils.sha256Hex(String.valueOf(row.get("snapshot_json"))),row.get("content_hash"));
 }
}
