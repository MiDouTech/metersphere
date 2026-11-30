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
  item.put("knowledge",BusinessKnowledgeContractTests.fixture());
  var first=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/migrations/commit",commit,200));assertEquals("DONE",first.get("state"));
  var replay=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/migrations/commit",commit,200));assertEquals(first,replay);
  assertEquals(2,service.versions("p",id).size());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_migration_item",Integer.class));
  verify(records,times(1)).saveLegacy(anyString(),anyString(),anyString(),anyString(),anyString(),anyString());
 }
 @SuppressWarnings("unchecked") @Test void missingSourcePolicyReturnsHttpValidationAndSavesIsolatedDraft() throws Exception {var request=publishRequest("http-missing-policy");var k=(Map<String,Object>)request.get("knowledge");((Map<?,?>)((List<?>)BusinessKnowledgeContractTests.first(k).get("parameters")).getFirst()).remove("sourcePolicy");String validation=postJson("/api/business-assets/knowledge/validate",request,200);assertTrue(validation.contains("sourcePolicy"));assertTrue(validation.contains("\"valid\":false"));String draft=postJson("/api/business-assets/knowledge/drafts",request,200);assertTrue(draft.contains("DRAFT"));assertTrue(draft.contains("knowledge.branches[0].parameters[0].sourcePolicy"));}
 @SuppressWarnings("unchecked") @Test void draftListUsesCamelCaseAndResumesByReturnedId() throws Exception {
 var saved=BusinessKnowledgeService.read(postJson("/api/business-assets/knowledge/drafts",publishRequest("camel-draft"),200));
 String body=http.perform(get("/api/business-assets/knowledge/drafts").param("sourceProjectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
 var rows=JSON.parseObject(body,new com.fasterxml.jackson.core.type.TypeReference<List<Map<String,Object>>>(){});var row=rows.getFirst();assertEquals(Set.of("draftId","assetId","schemaVersion","revision","state","updateTime"),row.keySet());assertEquals("2.0",row.get("schemaVersion"));assertEquals(saved.get("draftId"),row.get("draftId"));
 String resumed=http.perform(get("/api/business-assets/knowledge/drafts/"+row.get("draftId")).param("sourceProjectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertEquals(row.get("draftId"),BusinessKnowledgeService.read(resumed).get("draftId"));
 }
 @SuppressWarnings("unchecked") @Test void migrationJobUsesCamelCaseItemFields() throws Exception {
 var preview=previewLegacy();var original=(Map<String,Object>)((List<?>)preview.get("items")).getFirst();String batch=(String)preview.get("id");
 jdbc.update("INSERT INTO business_knowledge_migration_item(batch_id,source_version_id,source_hash,state,knowledge_version_id,record_id,error_code,update_time) VALUES(?,?,?,'FAILED','new-version','record','VERSION_CONFLICT',1)",batch,original.get("sourceVersionId"),original.get("sourceHash"));
 String body=http.perform(get("/api/business-assets/knowledge/migrations/"+batch).param("sourceProjectId","p")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();var row=(Map<String,Object>)((List<?>)BusinessKnowledgeService.read(body).get("items")).getFirst();assertEquals(Set.of("sourceVersionId","state","knowledgeVersionId","recordId","errorCode"),row.keySet());assertEquals(original.get("sourceVersionId"),row.get("sourceVersionId"));assertEquals("new-version",row.get("knowledgeVersionId"));assertEquals("record",row.get("recordId"));assertEquals("VERSION_CONFLICT",row.get("errorCode"));
 }
}
