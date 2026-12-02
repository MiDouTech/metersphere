package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import io.metersphere.agent.controller.*;
import io.metersphere.sdk.util.JSON;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** In-process HTTP integration; role boundary and record adapter are explicit fixture mocks. */
class BusinessKnowledgeHttpIntegrationTests extends KnowledgeMigrationServiceTests {
 MockMvc http;
 @BeforeEach void httpSetup(){http=MockMvcBuilders.standaloneSetup(new BusinessAssetController(service,knowledge),new BusinessKnowledgeController(knowledge,migration),new BusinessReuseRecordController(records)).defaultRequest(get("/").accept(MediaType.APPLICATION_JSON)).setControllerAdvice(new BusinessGovernanceExceptionHandler()).build();}
 String postJson(String path,Object body,int expected) throws Exception {return http.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(JSON.toJSONString(body))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();}
 @Test void realHttpDraftPublishValidationAndStaleConflict() throws Exception {
  var request=publishRequest("http-create");var created=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/publish",request,200));String id=(String)created.get("assetId");String current=(String)created.get("versionId");
  var legacy=new LinkedHashMap<String,Object>(Map.of("sourceProjectId","p","schemaVersion","1.0","assetId",id,"requestId","http-old-draft","document",Map.of("content","HTTP_PRIVATE_MARKER")));
  assertTrue(postJson("/api/business-assets",legacy,200).contains("DRAFT"));assertEquals(current,service.detail("p",id).get("currentVersionId"));
  String detail=http.perform(get("/api/business-assets/"+id).param("projectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertFalse(detail.contains("HTTP_PRIVATE_MARKER"));assertTrue(detail.contains("KNOWLEDGE"));
  var stale=publishRequest("http-stale");stale.put("assetId",id);assertTrue(postJson("/api/business-assets/knowledge/publish",stale,409).contains("VERSION_CONFLICT"));
  String validation=postJson("/api/business-assets/knowledge/validate",Map.of("sourceProjectId","p","knowledge",Map.of("classification",Map.of(),"branches",List.of())),200);assertTrue(validation.contains("knowledge.classification.platform"));assertTrue(validation.contains("\"valid\":false"));
 }
 @SuppressWarnings("unchecked") @Test void httpMigrationRejectsEmptyThenCommitsAndReplays() throws Exception {
  var seed=service.submit(request("http-migration-seed",null,0,"HTTP_LEGACY_MARKER"));String id=(String)seed.get("assetId");
  var preview=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/migrations/preview",Map.of("sourceProjectId","p","assetIds",List.of(id)),200));
  var item=new LinkedHashMap<>((Map<String,Object>)((List<?>)preview.get("items")).getFirst());item.put("knowledge",Map.of());item.put("fragments",List.of(Map.of("path","document.content","content","HTTP_LEGACY_MARKER")));
  var commit=new LinkedHashMap<String,Object>(Map.of("sourceProjectId","p","previewId",preview.get("id"),"expectedRevision",1,"requestId","http-migration","items",List.of(item)));
  assertTrue(postJson("/api/business-assets/knowledge/migrations/commit",commit,400).contains("KNOWLEDGE_SCHEMA_INVALID"));assertEquals(1,service.versions("p",id).size());
  // Record adapter is mocked explicitly; knowledge and migration transactions remain real.
  when(records.saveLegacy(anyString(),anyString(),anyString(),anyString(),anyString(),anyString())).thenReturn(Map.of("recordId","http-legacy-record"));
  item.put("knowledge",BusinessKnowledgeDocumentTests.fixture());
  var first=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/migrations/commit",commit,200));assertEquals("DONE",first.get("state"));
  var replay=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/migrations/commit",commit,200));assertEquals(first,replay);
  assertEquals(2,service.versions("p",id).size());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_migration_item",Integer.class));
  verify(records,times(1)).saveLegacy(anyString(),anyString(),anyString(),anyString(),anyString(),anyString());
 }
 @SuppressWarnings("unchecked") @Test void missingSourcePolicyReturnsHttpValidationAndSavesIsolatedDraft() throws Exception {var request=publishRequest("http-missing-policy");request.put("schemaVersion","2.0");request.put("knowledge",BusinessKnowledgeContractTests.fixture());var k=(Map<String,Object>)request.get("knowledge");((Map<?,?>)((List<?>)BusinessKnowledgeContractTests.first(k).get("parameters")).getFirst()).remove("sourcePolicy");String validation=postJson("/api/business-assets/knowledge/validate",request,200);assertTrue(validation.contains("sourcePolicy"));assertTrue(validation.contains("\"valid\":false"));String draft=postJson("/api/business-assets/knowledge/drafts",request,200);assertTrue(draft.contains("DRAFT"));assertTrue(draft.contains("knowledge.branches[0].parameters[0].sourcePolicy"));}
 @SuppressWarnings("unchecked") @Test void draftListUsesCamelCaseAndResumesByReturnedId() throws Exception {
 var saved=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/drafts",publishRequest("camel-draft"),200));
 String body=http.perform(get("/api/business-assets/knowledge/drafts").param("sourceProjectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
 var rows=JSON.parseObject(body,new com.fasterxml.jackson.core.type.TypeReference<List<Map<String,Object>>>(){});var row=rows.getFirst();assertEquals(Set.of("draftId","assetId","schemaVersion","revision","state","updateTime","title"),row.keySet());assertEquals("3.0",row.get("schemaVersion"));assertEquals(saved.get("draftId"),row.get("draftId"));
 String resumed=http.perform(get("/api/business-assets/knowledge/drafts/"+row.get("draftId")).param("sourceProjectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertEquals(row.get("draftId"),BusinessKnowledgeService.read(resumed).get("draftId"));
 }
 @SuppressWarnings("unchecked") @Test void migrationJobUsesCamelCaseItemFields() throws Exception {
 var preview=previewLegacy();var original=(Map<String,Object>)((List<?>)preview.get("items")).getFirst();String batch=(String)preview.get("id");
 jdbc.update("INSERT INTO business_knowledge_migration_item(batch_id,source_version_id,source_hash,state,knowledge_version_id,record_id,error_code,update_time) VALUES(?,?,?,'FAILED','new-version','record','VERSION_CONFLICT',1)",batch,original.get("sourceVersionId"),original.get("sourceHash"));
 String body=http.perform(get("/api/business-assets/knowledge/migrations/"+batch).param("sourceProjectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();var row=(Map<String,Object>)((List<?>)BusinessKnowledgeService.read(body).get("items")).getFirst();assertEquals(Set.of("sourceVersionId","state","knowledgeVersionId","recordId","errorCode"),row.keySet());assertEquals(original.get("sourceVersionId"),row.get("sourceVersionId"));assertEquals("new-version",row.get("knowledgeVersionId"));assertEquals("record",row.get("recordId"));assertEquals("VERSION_CONFLICT",row.get("errorCode"));
 }
 @Test void legacyBrowserPreservesNamesClassificationBranchesAndBodyWithoutMigration() throws Exception {
  var seed=service.submit(request("browser-legacy",null,0,"LEGACY_BODY_REMAINS_USABLE"));String id=(String)seed.get("assetId");
  var original=jdbc.queryForMap("SELECT snapshot_json,content_hash,status FROM business_asset_version WHERE id=?",seed.get("versionId"));var pointer=service.detail("p",id).get("currentVersionId");
  when(permissions.userHasPermission("actor","p","AI_EXECUTION:READ")).thenReturn(false);
  String list=http.perform(get("/api/business-assets").param("projectId","p").param("keyword","订单")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  assertTrue(list.contains("订单提交"));assertTrue(list.contains("system"));assertTrue(list.contains("\"branchCount\":1"));assertFalse(list.contains("待整理的历史业务资产"));
  String detail=http.perform(get("/api/business-assets/"+id).param("projectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertTrue(detail.contains("LEGACY_BODY_REMAINS_USABLE"));assertTrue(detail.contains("LEGACY_COMPATIBILITY"));assertTrue(detail.contains("提交"));
  String versions=http.perform(get("/api/business-assets/"+id+"/versions").param("projectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertTrue(versions.contains("LEGACY_BODY_REMAINS_USABLE"));
  assertEquals(original,jdbc.queryForMap("SELECT snapshot_json,content_hash,status FROM business_asset_version WHERE id=?",seed.get("versionId")));assertEquals(pointer,service.detail("p",id).get("currentVersionId"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_migration",Integer.class));
  var token=new io.metersphere.system.domain.AgentToken();token.setId("t");token.setUserId("actor");io.metersphere.agent.security.AgentTokenContext.set(token);
  try {String agent=http.perform(get("/api/business-assets/"+id).param("projectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertFalse(agent.contains("LEGACY_BODY_REMAINS_USABLE"));}finally{io.metersphere.agent.security.AgentTokenContext.clear();}
 }
 @Test void ordinaryMigrationCompletesWithNoFactsKeyAndRetainsOriginalSnapshot() throws Exception {
  var emptyCipher=new io.metersphere.agent.security.AgentFactCipher();var realRecords=new BusinessReuseRecordService(jdbc,global,permissions,emptyCipher,mock(ExternalExecutorService.class),mock(EvidenceCatalogService.class));migration=new KnowledgeMigrationService(jdbc,global,service,knowledge,realRecords,emptyCipher,new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));httpSetup();
  var seed=service.submit(request("no-key-legacy",null,0,"ORIGINAL_NO_KEY_MARKER"));var before=jdbc.queryForMap("SELECT snapshot_json,content_hash,status FROM business_asset_version WHERE id=?",seed.get("versionId"));
  var preview=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/migrations/preview",Map.of("sourceProjectId","p","assetIds",List.of(seed.get("assetId"))),200));assertEquals("PREVIEW",preview.get("state"));
  assertFalse(jdbc.queryForObject("SELECT plan_json FROM business_knowledge_migration",String.class).startsWith("factenc:"));
  var result=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/migrations/commit",approved(preview,"no-key-commit"),200));assertEquals("DONE",result.get("state"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));var after=jdbc.queryForMap("SELECT snapshot_json,content_hash,status FROM business_asset_version WHERE id=?",seed.get("versionId"));assertEquals(before.get("snapshot_json"),after.get("snapshot_json"));assertEquals(before.get("content_hash"),after.get("content_hash"));assertEquals("HISTORY",after.get("status"));
 }
 @Test void sensitiveDraftAndPublishAreRejectedWithoutAnyPersistence() throws Exception {
  for(String schema:List.of("1.0","2.0","3.0"))for(var secret:List.of(Map.of("password","private-value"),Map.of("accessToken","private-value"),Map.of("Cookie","session=private-value"),Map.of("note","密码：private-value"))) {
   var request=publishRequest(UUID.randomUUID().toString());request.put("schemaVersion",schema);request.put("extra",secret);
   String result=postJson("/api/business-assets",request,400);assertTrue(result.contains("KNOWLEDGE_SECRET_REJECTED"));assertTrue(result.contains("path"));assertFalse(result.contains("private-value"));
  }
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_draft",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_asset_version",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_operation",Integer.class));
 }
 @Test void humanCanSelectHistoricalLegacyVersionWithoutForcedMigration() throws Exception {
  var first=service.submit(request("select-old",null,0,"ORIGINAL_VERSION_ONE"));String id=(String)first.get("assetId");service.submit(request("select-next",id,1,"ORIGINAL_VERSION_TWO"));var before=jdbc.queryForList("SELECT snapshot_json,content_hash FROM business_asset_version ORDER BY version_no");var detail=service.detail("p",id);
  postJson("/api/business-assets/"+id+"/current-version",Map.of("projectId","p","versionId",first.get("versionId"),"revision",detail.get("revision"),"reason","恢复历史规则"),200);
  assertEquals(first.get("versionId"),service.detail("p",id).get("currentVersionId"));assertEquals(before,jdbc.queryForList("SELECT snapshot_json,content_hash FROM business_asset_version ORDER BY version_no"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_migration",Integer.class));
 }
 @Test void encryptedOldMigrationPlanStillReadsWithOriginalKeyButNewPreviewIsPlain() {
  var preview=previewLegacy();String id=(String)preview.get("id");var cipher=(io.metersphere.agent.security.AgentFactCipher)org.springframework.test.util.ReflectionTestUtils.getField(migration,"cipher");String plain=jdbc.queryForObject("SELECT plan_json FROM business_knowledge_migration WHERE id=?",String.class,id);assertFalse(plain.startsWith("factenc:"));jdbc.update("UPDATE business_knowledge_migration SET plan_json=? WHERE id=?",cipher.protectAll(plain),id);when(records.saveLegacy(anyString(),anyString(),anyString(),anyString(),anyString(),anyString())).thenReturn(Map.of("recordId","old-legacy"));assertEquals("DONE",migration.commit(approved(preview,"encrypted-compat")).get("state"));assertFalse(jdbc.queryForObject("SELECT plan_json FROM business_knowledge_migration WHERE id=?",String.class,id).startsWith("factenc:"));
 }
 @SuppressWarnings("unchecked") @Test void migrationRefusesSensitiveFragmentsBeforeAnyCommitWrites() throws Exception {
  var preview=previewLegacy();var input=new LinkedHashMap<>((Map<String,Object>)((List<?>)preview.get("items")).getFirst());input.put("knowledge",BusinessKnowledgeDocumentTests.fixture());input.put("fragments",List.of(Map.of("path","old","content","Cookie=session-private")));var request=Map.<String,Object>of("sourceProjectId","p","previewId",preview.get("id"),"expectedRevision",1,"requestId","reject-fragment","items",List.of(input));
  String result=postJson("/api/business-assets/knowledge/migrations/commit",request,400);assertTrue(result.contains("KNOWLEDGE_SECRET_REJECTED"));assertFalse(result.contains("session-private"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_migration_item",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_asset_version",Integer.class));
 }
 @Test void unusedSensitiveMigrationJustificationCannotReachPlanOrReceipt() throws Exception {
  var preview=previewLegacy();String id=(String)preview.get("id");String before=jdbc.queryForObject("SELECT plan_json FROM business_knowledge_migration WHERE id=?",String.class,id);var request=new LinkedHashMap<>(approved(preview,"reject-unused-justification"));var item=(Map<String,Object>)((List<?>)request.get("items")).getFirst();item.put("stableRuleJustifications",List.of(Map.of("path","unused","reason","Cookie=session-private")));
  String result=postJson("/api/business-assets/knowledge/migrations/commit",request,400);assertTrue(result.contains("KNOWLEDGE_SECRET_REJECTED"));assertFalse(result.contains("session-private"));assertEquals(before,jdbc.queryForObject("SELECT plan_json FROM business_knowledge_migration WHERE id=?",String.class,id));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_migration_item",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_operation WHERE request_id='reject-unused-justification'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));
 }
 @Test void v3PublishesMaintainedTitleAndChaptersWithoutRecordCoupling() throws Exception {
  var request=new LinkedHashMap<String,Object>(Map.of("sourceProjectId","p","schemaVersion","3.0","baseVersion",0,"requestId","doc-v3","knowledge",BusinessKnowledgeDocumentTests.fixture()));
  var created=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/publish",request,200));String id=(String)created.get("assetId");
  String detail=http.perform(get("/api/business-assets/"+id).param("projectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertTrue(detail.contains("订单处理"));assertTrue(detail.contains("业务范围"));assertTrue(detail.contains("关联流程"));assertFalse(detail.contains("supportRecordIds"));assertFalse(detail.contains("recentVerification"));
  String snapshot=jdbc.queryForObject("SELECT snapshot_json FROM business_asset_version WHERE id=?",String.class,created.get("versionId"));assertFalse(snapshot.contains("supportRecordIds"));assertFalse(snapshot.contains("supportSummaries"));assertEquals("订单处理",jdbc.queryForObject("SELECT title FROM business_asset_version WHERE id=?",String.class,created.get("versionId")));knowledge.list("p","订单处理",false);verify(records,never()).knowledgeSummary(anyString(),anyString());verify(records,never()).supportSummaries(anyString(),anyList());
 }
 @Test void schema2UploadIsCompatibilityDraftAndCannotReplaceCurrentKnowledge() throws Exception {
  var old=service.submit(request("old-v2-draft",null,0,"ORIGINAL_RETAINS"));String id=(String)old.get("assetId");var oldPointer=service.detail("p",id).get("currentVersionId");
  var input=new LinkedHashMap<String,Object>(Map.of("sourceProjectId","p","schemaVersion","2.0","baseVersion",1,"assetId",id,"requestId","schema2-compat","knowledge",BusinessKnowledgeContractTests.fixture()));String result=postJson("/api/business-assets",input,200);assertTrue(result.contains("DRAFT"));assertEquals(oldPointer,service.detail("p",id).get("currentVersionId"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_asset_version",Integer.class));
 }
 @Test void documentsWithOptionalClassificationRemainDistinctAndVersionSelectable() throws Exception {
  var one=publishRequest("metadata-optional-one");var first=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/publish",one,200));var two=publishRequest("metadata-optional-two");((Map<String,Object>)two.get("knowledge")).put("title","另一份业务知识");var second=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/publish",two,200));assertNotEquals(first.get("assetId"),second.get("assetId"));
  one.put("assetId",first.get("assetId"));one.put("baseVersion",1);one.put("requestId","metadata-update");((Map<String,Object>)one.get("knowledge")).put("title","改后的独立标题");postJson("/api/business-assets/knowledge/publish",one,200);var detail=service.detail("p",(String)first.get("assetId"));postJson("/api/business-assets/"+first.get("assetId")+"/current-version",Map.of("projectId","p","versionId",first.get("versionId"),"revision",detail.get("revision"),"reason","恢复文档版本"),200);assertEquals(first.get("versionId"),service.detail("p",(String)first.get("assetId")).get("currentVersionId"));
 }
 @Test void relatedProcessesAreAuthorizedAndRecheckedOnRead() throws Exception {
  var target=service.submit(request("related-target",null,0,"TARGET_PRIVATE_BODY"));String targetId=(String)target.get("assetId");var input=publishRequest("related-doc");((Map<String,Object>)input.get("knowledge")).put("relatedProcesses",List.of(Map.of("assetId",targetId,"versionId",target.get("versionId"),"description","后续流程")));var own=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/publish",input,200));String body=http.perform(get("/api/business-assets/"+own.get("assetId")).param("projectId","p")).andReturn().getResponse().getContentAsString();assertTrue(body.contains("relatedProcessLinks"));assertFalse(body.contains("TARGET_PRIVATE_BODY"));
  jdbc.update("DELETE FROM business_asset_reader WHERE asset_id=?",targetId);jdbc.update("INSERT INTO business_asset_reader(asset_id,user_id) VALUES(?,?)",targetId,"other");body=http.perform(get("/api/business-assets/"+own.get("assetId")).param("projectId","p")).andReturn().getResponse().getContentAsString();assertTrue(body.contains("\"available\":false"));assertFalse(body.contains("订单提交"));var blocked=publishRequest("related-denied");((Map<String,Object>)blocked.get("knowledge")).put("relatedProcesses",List.of(Map.of("assetId",targetId)));assertThrows(RuntimeException.class,()->knowledge.publish(blocked));
 }
 @Test void relatedLegacyFlowWithoutCurrentPointerRemainsReadable() throws Exception {
  var target=service.submit(request("related-null-pointer",null,0,"LEGACY_RELATED_BODY"));String id=(String)target.get("assetId");jdbc.update("UPDATE business_asset SET current_version_id=NULL WHERE id=?",id);
  var input=publishRequest("related-null-document");((Map<String,Object>)input.get("knowledge")).put("relatedProcesses",List.of(Map.of("assetId",id)));var own=knowledge.publish(input);
  var result=knowledge.knowledge("p",(String)own.get("assetId"),null);var links=BusinessKnowledgeService.items(result.get("relatedProcessLinks"));assertEquals(1,links.size());assertEquals(true,links.getFirst().get("available"));assertFalse(result.toString().contains("LEGACY_RELATED_BODY"));assertNull(jdbc.queryForObject("SELECT current_version_id FROM business_asset WHERE id=?",String.class,id));
 }
 @Test void continueDraftListReturnsRealTitleAndExcludesPublishedWithoutDeletingHistory() throws Exception {
  var input=publishRequest("named-draft-save");var draft=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/drafts",input,200));String id=(String)draft.get("draftId");
  String listing=http.perform(get("/api/business-assets/knowledge/drafts").param("sourceProjectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertTrue(listing.contains("订单处理"));
  input.put("draftId",id);input.put("expectedRevision",1);input.put("requestId","named-draft-publish");postJson("/api/business-assets/knowledge/publish",input,200);
  listing=http.perform(get("/api/business-assets/knowledge/drafts").param("sourceProjectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertEquals("[]",listing);assertEquals("PUBLISHED",knowledge.readDraft("p",id).get("state"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_draft",Integer.class));
 }
 @Test void agentPublishRetainsSourceOwnershipBoundaryWhileBrowserNeedsNoSession() {
  var token=new io.metersphere.system.domain.AgentToken();token.setId("fixture-token");token.setUserId("actor");io.metersphere.agent.security.AgentTokenContext.set(token);
  try {assertEquals("EXECUTOR_SOURCE_REQUIRED",assertThrows(BusinessGovernanceException.class,()->knowledge.publish(publishRequest("agent-no-source"))).code());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_asset_version",Integer.class));}
  finally {io.metersphere.agent.security.AgentTokenContext.clear();}
  assertEquals("CURRENT",knowledge.publish(publishRequest("browser-no-source")).get("status"));
 }
 @Test void knowledgeRejectsExecutionCouplingFieldsBeforePersistence() throws Exception {
  for(String field:List.of("supportRecordIds","supportSummaries","actualInputs","executionRecords","includeExecutionFacts")){var request=publishRequest("reject-"+field);request.put(field,List.of());String result=postJson("/api/business-assets/knowledge/publish",request,400);assertTrue(result.contains("KNOWLEDGE_SCHEMA_INVALID"));}for(String schema:List.of("1.0","2.0")){var legacy=new LinkedHashMap<String,Object>(Map.of("sourceProjectId","p","schemaVersion",schema,"requestId","reject-old-"+schema,"knowledge",BusinessKnowledgeContractTests.fixture(),"actualInputs",Map.of("activityId","historical-value")));assertTrue(postJson("/api/business-assets",legacy,400).contains("KNOWLEDGE_SCHEMA_INVALID"));}assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_draft",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_asset_version",Integer.class));
 }
 @Test void unreadableTraceabilityTargetDoesNotRollbackReadableDetail() throws Exception {
  var own=knowledge.publish(publishRequest("trace-own"));var target=knowledge.publish(publishRequest("trace-target"));
  jdbc.update("INSERT INTO business_asset_relation(project_id,source_id,target_id,relation_type,create_time) VALUES(?,?,?,'MERGED_INTO',1)","p",own.get("assetId"),target.get("assetId"));
  jdbc.update("DELETE FROM business_asset_reader WHERE asset_id=?",target.get("assetId"));
  jdbc.update("INSERT INTO business_asset_reader(asset_id,user_id) VALUES(?,?)",target.get("assetId"),"other");
  String body=http.perform(get("/api/business-assets/"+own.get("assetId")).param("projectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  assertTrue(body.contains("\"relations\":[]"));assertFalse(body.contains(String.valueOf(target.get("assetId"))));
 }}
