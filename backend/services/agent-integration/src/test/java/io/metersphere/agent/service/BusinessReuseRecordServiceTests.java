package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import io.metersphere.agent.security.AgentFactCipher;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

class BusinessReuseRecordServiceTests {
  @Test void taskAndSubmissionRecordsIncludeActualResultSummaries() {
    jdbc.execute("CREATE TABLE ai_execution_task(id varchar(64),project_id varchar(64),name varchar(255))");
    jdbc.execute("CREATE TABLE ai_execution_attempt(id varchar(64),task_id varchar(64))");
    jdbc.execute("CREATE TABLE ai_execution_step_result(execution_id varchar(64),step_id varchar(64),attempt int,status varchar(24))");
    jdbc.execute("CREATE TABLE functional_case(id varchar(64),project_id varchar(64),name varchar(255),deleted int)");
    jdbc.execute("CREATE TABLE agent_case_submission(id varchar(64),project_id varchar(64),case_id varchar(64),result varchar(24))");
    jdbc.update("INSERT INTO ai_execution_task VALUES('task','project','托管任务')");jdbc.update("INSERT INTO ai_execution_attempt VALUES('attempt','task')");
    jdbc.update("INSERT INTO ai_execution_step_result VALUES('attempt','one',1,'FAILED'),('attempt','one',2,'SUCCESS'),('attempt','two',1,'FAILED')");
    jdbc.update("INSERT INTO functional_case VALUES('case','project','已提交用例',0)");jdbc.update("INSERT INTO agent_case_submission VALUES('submission','project','case','SUCCESS')");
    for(String type:List.of("TASK","SUBMISSION")) {
      String source=type.equals("TASK")?"attempt":"submission";
      jdbc.update("INSERT INTO business_reuse_record VALUES(?,?,?,?,?,'FAIL',1,?,NULL,'actor',1,1)",type,"org","project",type,source,"{\"knowledgeRefs\":[],\"configRefs\":[],\"datasetRefs\":[],\"evidenceRefs\":[]}");
    }
    var records=(List<Map<String,Object>>)service.list("project",null,1,20).get("records");
    assertEquals(2,records.size());
    var task=records.stream().filter(row->row.get("sourceType").equals("TASK")).findFirst().orElseThrow();
    assertEquals(Map.of("total",2,"passed",1,"failed",1,"notExecuted",0),task.get("resultSummary"));
    var submission=records.stream().filter(row->row.get("sourceType").equals("SUBMISSION")).findFirst().orElseThrow();
    assertEquals(Map.of("total",1,"passed",1,"failed",0,"notExecuted",0),submission.get("resultSummary"));
  }
  @Test void sourceReadDiscoversArchiveCreatedAfterInitialNotReady(){
    noKnowledgeReferencesStillAllowRunningFactsAndGlobalListing();
    assertEquals("NOT_READY",((Map<?,?>)service.sourceFacts("project","EXTERNAL_SESSION","standalone").get("archive")).get("state"));
    jdbc.update("INSERT INTO agent_execution_archive VALUES('new-archive','EXTERNAL_SESSION','standalone','PENDING')");
    assertEquals("new-archive",((Map<?,?>)service.sourceFacts("project","EXTERNAL_SESSION","standalone").get("archive")).get("id"));
  }
  @Test void noKnowledgeReferencesStillAllowRunningFactsAndGlobalListing() {
    jdbc.execute("CREATE TABLE external_executor_session(id varchar(64),project_id varchar(64),actor_id varchar(64),token_id varchar(64),status varchar(32))");
    jdbc.update("INSERT INTO external_executor_session VALUES('standalone','project','actor','token','RUNNING')");
    when(external.monitor(anyString(),anyString())).thenReturn(Map.of("events",List.of()));
    var request=new LinkedHashMap<String,Object>();
    request.put("sourceProjectId","project");request.put("sourceType","EXTERNAL_SESSION");request.put("sourceId","standalone");request.put("requestId","without-knowledge");request.put("status","RUNNING");
    request.put("frozenStepKeys",List.of("check-login"));request.put("steps",List.of());
    var receipt=service.save(request);
    assertEquals(List.of(),service.detail("project",(String)receipt.get("recordId")).get("knowledgeRefs"));
    assertEquals(1,((List<?>)service.list("project",null,1,20).get("records")).size());
    jdbc.update("INSERT INTO external_executor_session VALUES('another','project','actor','token','RUNNING')");
    request.put("sourceId","another");request.put("requestId","another-record");service.save(request);
    assertEquals(1,((List<?>)service.list("project",null,1,20,null,"EXTERNAL_SESSION","standalone").get("records")).size());
  }
  JdbcTemplate jdbc;
  BusinessReuseRecordService service;
  GlobalAssetAccess global;
  ExternalExecutorService external;
  EvidenceCatalogService catalog;
  @BeforeEach void setup() throws Exception {
    jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1","sa",""));
    jdbc.execute("CREATE TABLE agent_run_lifecycle(session_id varchar(64),title varchar(255),previous_session_id varchar(64),phase varchar(24),outcome varchar(24),scope_json longtext,materials_json longtext,result_json longtext)");
    jdbc.execute("CREATE TABLE agent_execution_archive(id varchar(64),source_type varchar(32),run_id varchar(64),state varchar(24))");
    jdbc.execute("CREATE TABLE organization(id varchar(64) primary key)");
    jdbc.update("INSERT INTO organization VALUES('org')");
    jdbc.execute("CREATE TABLE business_asset(id varchar(64),organization_id varchar(64))");
    jdbc.execute("CREATE TABLE business_asset_reader(asset_id varchar(64),user_id varchar(64))");
    jdbc.execute("CREATE TABLE business_asset_version(id varchar(64),asset_id varchar(64),content_hash varchar(64))");
    jdbc.update("INSERT INTO business_asset VALUES('asset','org')");
    jdbc.update("INSERT INTO business_asset_version VALUES('version','asset','hash')");
    jdbc.execute("CREATE TABLE business_reuse_record(id varchar(64) primary key,organization_id varchar(64),source_project_id varchar(64),source_type varchar(32),source_id varchar(64),status varchar(32),revision int,refs_json longtext,supplement_json longtext,actor_id varchar(64),create_time bigint,update_time bigint)");
    jdbc.execute("CREATE TABLE business_reuse_operation(organization_id varchar(64),actor_id varchar(64),operation varchar(32),request_id varchar(128),request_hash varchar(64),record_id varchar(64),revision int,status varchar(32),primary key(organization_id,actor_id,operation,request_id))");
    jdbc.execute("CREATE TABLE business_reuse_knowledge_ref(record_id varchar(64),asset_id varchar(64),version_id varchar(64),branch_key varchar(128),primary key(record_id,version_id,branch_key))");
    global=mock(GlobalAssetAccess.class);
    when(global.authorize("project","BUSINESS_ASSET:WRITE")).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
    when(global.authorize("project","BUSINESS_ASSET:READ")).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
    when(global.context("project")).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
    var cipher=new AgentFactCipher();
    ReflectionTestUtils.setField(cipher,"encodedKey",Base64.getEncoder().encodeToString(new byte[32]));
    external=mock(ExternalExecutorService.class); catalog=mock(EvidenceCatalogService.class);
    service=new BusinessReuseRecordService(jdbc,global,new AgentBusinessAccess(jdbc),cipher,external,catalog);
    sourceRbac();
  }
  @Test void legacyKeepsPlainFragmentsWithoutKeyAndReplaysExactRequest() {
    ReflectionTestUtils.setField(service,"cipher",new AgentFactCipher());
    var first=service.saveLegacy("project","asset","version","hash","activity-34665","request");
    assertEquals(first,service.saveLegacy("project","asset","version","hash","activity-34665","request"));
    assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));
    var row=jdbc.queryForMap("SELECT source_type,source_id,supplement_json FROM business_reuse_record");
    assertEquals("LEGACY_UNATTRIBUTED",row.get("source_type")); assertNull(row.get("source_id"));
    assertTrue(String.valueOf(row.get("supplement_json")).contains("activity-34665"));
    assertTrue(service.detail("project",(String)first.get("recordId")).toString().contains("activity-34665"));
    assertThrows(BusinessGovernanceException.class,()->service.saveLegacy("project","asset","version","hash","different","request"));
  }
  @Test void crossOrganizationVersionCannotCreateRecord() {
    jdbc.update("UPDATE business_asset SET organization_id='other'");
    assertThrows(BusinessGovernanceException.class,()->service.saveLegacy("project","asset","version","hash","fragment","request"));
    assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));
  }
  @Test void legacyRequiresSourceFactsPermissionAndAssetReaderAssignment() {
    jdbc.update("INSERT INTO business_asset_reader VALUES('asset','other')");
    assertThrows(RuntimeException.class,()->service.saveLegacy("project","asset","version","hash","facts","request"));
    jdbc.update("DELETE FROM business_asset_reader");jdbc.update("DELETE FROM user_role_relation");
    assertThrows(RuntimeException.class,()->service.saveLegacy("project","asset","version","hash","facts","request"));
    assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));
  }
  @Test void legacyKillSwitchAllowsOnlyAuthorizedExistingReceiptReplay() {
    var first=service.saveLegacy("project","asset","version","hash","facts","request");
    var token=new io.metersphere.system.domain.AgentToken();token.setId("token");token.setUserId("actor");
    io.metersphere.agent.security.AgentTokenContext.set(token);
    try {
      ReflectionTestUtils.setField(service,"writesEnabled",false);
      assertEquals(first,service.saveLegacy("project","asset","version","hash","facts","request"));
      assertEquals("MCP_BUSINESS_WRITE_DISABLED",assertThrows(BusinessGovernanceException.class,()->service.saveLegacy("project","asset","version","hash","facts","new-request")).code());
      jdbc.update("DELETE FROM user_role_relation");
      assertThrows(RuntimeException.class,()->service.saveLegacy("project","asset","version","hash","facts","request"));
    } finally {io.metersphere.agent.security.AgentTokenContext.clear();}
  }
  @Test void referenceMetadataIsReauthorizedAndNeverResolvesSecrets() {
    externalRootChecksSessionOwnerOnWriteAndReadsOriginalMonitor();
    var configurations=mock(SharedConfigurationService.class);
    var datasets=mock(DataAssetService.class);
    ReflectionTestUtils.setField(service,"sharedConfigurations",configurations);
    ReflectionTestUtils.setField(service,"dataAssets",datasets);
    when(configurations.versions("project","config")).thenReturn(List.of(Map.of("versionNo",2)));
    when(datasets.versions("project","dataset")).thenReturn(List.of(Map.of("id","data-version")));
    jdbc.update("UPDATE business_reuse_record SET refs_json=?","{\"configRefs\":[{\"id\":\"config\",\"version\":2}],\"datasetRefs\":[{\"id\":\"dataset\",\"versionId\":\"data-version\"}]}");
    assertNotNull(service.detail("project","record").get("configRefs"));
    verify(configurations).versions("project","config");
    verify(datasets).versions("project","dataset");
    when(global.authorize("project","SHARED_CONFIGURATION:READ")).thenThrow(AgentBusinessAccess.denied());
    assertThrows(RuntimeException.class,()->service.detail("project","record"));
    doReturn(new GlobalAssetAccess.Scope("org","actor")).when(global).authorize("project","SHARED_CONFIGURATION:READ");
    when(datasets.versions("project","dataset")).thenThrow(AgentBusinessAccess.denied());
    assertThrows(RuntimeException.class,()->service.detail("project","record"));
    verify(configurations,never()).read(anyString(),anyString(),anyInt(),anyBoolean());
    verify(datasets,never()).content(anyString(),anyString(),anyString());
  }
  @Test void twoRealSessionRootsKeepIndependentInputsAndFixedKnowledgeEvidence() {
    jdbc.execute("ALTER TABLE business_asset_version ADD snapshot_json longtext");
    String snapshot="{\"knowledge\":{\"branches\":[{\"branchKey\":\"save\",\"steps\":[{\"stepKey\":\"save\"}]}]}}";
    jdbc.update("UPDATE business_asset_version SET snapshot_json=?",snapshot);
    jdbc.execute("CREATE TABLE external_executor_session(id varchar(64),project_id varchar(64),actor_id varchar(64),token_id varchar(64),status varchar(32))");
    jdbc.execute("CREATE TABLE external_executor_evidence(id varchar(64),session_id varchar(64))");
    jdbc.update("INSERT INTO external_executor_session VALUES('one','project','actor','token','RUNNING'),('two','project','actor','token','RUNNING')");
    jdbc.update("INSERT INTO external_executor_evidence VALUES('image-one','one'),('image-two','two')");
    when(external.monitor(anyString(),anyString())).thenReturn(Map.of("events",List.of()));
    List<String> ids=new ArrayList<>();
    for(String session:List.of("one","two")) {
      var request=new LinkedHashMap<String,Object>();
      request.put("sourceProjectId","project");request.put("sourceType","EXTERNAL_SESSION");request.put("sourceId",session);request.put("requestId","save-"+session);request.put("expectedRevision",0);request.put("status","RUNNING");
      request.put("knowledgeRefs",List.of(Map.of("assetId","asset","versionId","version","branchKey","save")));
      request.put("evidenceRefs",List.of(Map.of("sourceType","EXTERNAL_SESSION","evidenceId","image-"+session)));
      request.put("actualInputs",Map.of("activityId","activity-"+session));request.put("frozenStepKeys",List.of("save"));request.put("steps",List.of());
      var receipt=service.save(request);ids.add((String)receipt.get("recordId"));
      assertEquals(receipt,service.save(request));
    }
    assertNotEquals(ids.getFirst(),ids.getLast());
    assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));
    assertEquals(snapshot,jdbc.queryForObject("SELECT snapshot_json FROM business_asset_version",String.class));
    for(int i=0;i<ids.size();i++) {
      var record=service.detail("project",ids.get(i));
      assertEquals("version",((Map<?,?>)((List<?>)record.get("knowledgeRefs")).getFirst()).get("versionId"));
      assertTrue(record.get("supplement").toString().contains(i==0?"activity-one":"activity-two"));
      assertTrue(jdbc.queryForObject("SELECT supplement_json FROM business_reuse_record WHERE id=?",String.class,ids.get(i)).contains("activity-"));
    }
  }
  @Test void externalSaveRejectsCredentialValuesBeforePersistence() {
    twoRealSessionRootsKeepIndependentInputsAndFixedKnowledgeEvidence();
    for(var secret:List.of(Map.of("password","private-pass"),Map.of("token","private-token"),Map.of("cookie","session=private"),Map.of("密码","中文私密口令"),Map.of("observed","密钥：中文私密值"))) {
      var request=new LinkedHashMap<String,Object>();
      request.put("sourceProjectId","project");request.put("sourceType","EXTERNAL_SESSION");request.put("sourceId","one");request.put("requestId",UUID.randomUUID().toString());request.put("expectedRevision",0);request.put("status","RUNNING");
      request.put("knowledgeRefs",List.of(Map.of("assetId","asset","versionId","version","branchKey","save")));
      request.put("actualInputs",secret);request.put("frozenStepKeys",List.of("save"));request.put("steps",List.of());
      assertEquals("RECORD_SECRET_REFERENCE_REQUIRED",assertThrows(BusinessGovernanceException.class,()->service.save(request)).code());
    }
    assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));
    assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_operation",Integer.class));
  }
  @Test void publicRequestStatusSelectsSaveReceiptWhenLegacyHasSameRequestKey() {
    twoRealSessionRootsKeepIndependentInputsAndFixedKnowledgeEvidence();
    String saved=jdbc.queryForObject("SELECT record_id FROM business_reuse_operation WHERE operation='SAVE' AND request_id='save-one'",String.class);
    var legacy=service.saveLegacy("project","asset","version","hash","historical fragment","save-one");
    assertNotEquals(saved,legacy.get("recordId"));
    assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_operation WHERE request_id='save-one'",Integer.class));
    assertEquals(saved,service.requestStatus("project","save-one").get("recordId"));
    service.saveLegacy("project","asset","version","hash","historical fragment","legacy-only");
    assertEquals(Map.of("status","NOT_FOUND"),service.requestStatus("project","legacy-only"));
  }
  @Test void summaryPagesNeverReadFactsAndAreStableAcrossLargeMetadataWindow() {
    twoRealSessionRootsKeepIndependentInputsAndFixedKnowledgeEvidence();
    for(int i=0;i<520;i++) {
      String id="bulk-"+String.format("%04d",i);
      jdbc.update("INSERT INTO business_reuse_record VALUES(?,'org','project','EXTERNAL_SESSION','one','PASS',1,?,?,'actor',?,?)",id,"{\"knowledgeRefs\":[{\"assetId\":\"asset\",\"versionId\":\"version\",\"branchKey\":\"save\"}]}","factenc:v1:INVALID",100+i,100+i);
      jdbc.update("INSERT INTO business_reuse_knowledge_ref VALUES(?,'asset','version','save')",id);
    }
    clearInvocations(external);
    var first=service.list("project","asset",1,20);var second=service.list("project","asset",2,20);
    assertEquals(20L,first.get("total"));assertEquals(false,first.get("totalExact"));assertEquals(true,first.get("hasMore"));
    var ids=new HashSet<>();for(Object row:(List<?>)first.get("records"))ids.add(((Map<?,?>)row).get("recordId"));
    for(Object row:(List<?>)second.get("records"))assertTrue(ids.add(((Map<?,?>)row).get("recordId")));
    assertEquals(40,ids.size());assertEquals(100L,service.knowledgeSummary("project","asset").get("total"));
    var allIds=new HashSet<>();String cursor=null;
    do {var result=service.list("project","asset",1,100,cursor);for(Object row:(List<?>)result.get("records"))assertTrue(allIds.add(((Map<?,?>)row).get("recordId")));cursor=(String)result.get("nextCursor");}while(!cursor.isEmpty());
    assertEquals(522,allIds.size());
    jdbc.update("INSERT INTO business_asset VALUES('restricted-ref','org')");jdbc.update("INSERT INTO business_asset_version(id,asset_id,content_hash) VALUES('restricted-version','restricted-ref','hash')");jdbc.update("INSERT INTO business_asset_reader VALUES('restricted-ref','another-user')");
    jdbc.update("UPDATE business_reuse_record SET refs_json=? WHERE id=(SELECT record_id FROM business_reuse_operation WHERE request_id='save-one')","{\"knowledgeRefs\":[{\"assetId\":\"asset\",\"versionId\":\"version\"},{\"assetId\":\"restricted-ref\",\"versionId\":\"restricted-version\"}]}");
    assertEquals(99L,service.list("project","asset",1,100).get("total"));
    verify(external,never()).monitor(anyString(),anyString());
    var token=new io.metersphere.system.domain.AgentToken();token.setId("different-token");token.setUserId("actor");io.metersphere.agent.security.AgentTokenContext.set(token);
    try{assertEquals(0L,service.list("project","asset",1,20).get("total"));}finally{io.metersphere.agent.security.AgentTokenContext.clear();}
    jdbc.update("INSERT INTO business_asset_reader VALUES('asset','different-user')");assertEquals(0L,service.list("project","asset",1,20).get("total"));jdbc.update("DELETE FROM business_asset_reader");
    jdbc.update("DELETE FROM user_role_relation");assertEquals(0L,service.list("project","asset",1,20).get("total"));
  }
  @Test void secretReferenceTextAndRevisionReasonsNeverReachPlaintextRows() {
    twoRealSessionRootsKeepIndependentInputsAndFixedKnowledgeEvidence();
    jdbc.execute("CREATE TABLE business_reuse_revision(record_id varchar(64),revision int,status varchar(32),supplement_json longtext,actor_id varchar(64),reason varchar(1000),create_time bigint)");
    String id=jdbc.queryForObject("SELECT record_id FROM business_reuse_operation WHERE request_id='save-one'",String.class);
    var detail=service.detail("project",id);
    var request=new LinkedHashMap<String,Object>();
    request.put("sourceProjectId","project");request.put("sourceType","EXTERNAL_SESSION");request.put("sourceId","one");request.put("expectedRevision",0);request.put("status","RUNNING");request.put("knowledgeRefs",detail.get("knowledgeRefs"));
    for(String secret:List.of("密码：123456","password=private-password")) {
      request.put("requestId",UUID.randomUUID().toString());
      request.put("configRefs",List.of(Map.of("id","legal-config-id","version",1,"purpose",secret)));
      assertEquals("RECORD_SECRET_REFERENCE_REQUIRED",assertThrows(BusinessGovernanceException.class,()->service.save(request)).code());
      request.remove("configRefs");
      request.put("datasetRefs",List.of(Map.of("id","legal-data-id","versionId","dv","recordKeys",List.of("row"),"usageStatus","UNUSED","reuseConditions",secret)));
      assertEquals("RECORD_SECRET_REFERENCE_REQUIRED",assertThrows(BusinessGovernanceException.class,()->service.save(request)).code());
      request.remove("datasetRefs");
    }
    request.put("recordId",id);request.put("expectedRevision",1);request.put("evidenceRefs",detail.get("evidenceRefs"));request.put("frozenStepKeys",List.of("save"));request.put("steps",List.of());
    for(String secret:List.of("密码：123456","password=private-password","Cookie=session-private")) {
      request.put("requestId",UUID.randomUUID().toString());request.put("revisionReason",secret);
      assertEquals("RECORD_SECRET_REFERENCE_REQUIRED",assertThrows(BusinessGovernanceException.class,()->service.save(request)).code());
    }
    assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));
    assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_operation",Integer.class));
    assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_revision",Integer.class));
    assertEquals(1,jdbc.queryForObject("SELECT revision FROM business_reuse_record WHERE id=?",Integer.class,id));
  }
  @Test void datasetUsageChangesDoNotInvalidateFrozenExecutionSnapshot() {
    twoRealSessionRootsKeepIndependentInputsAndFixedKnowledgeEvidence();
    jdbc.execute("CREATE TABLE data_asset(id varchar(64),organization_id varchar(64),deleted boolean)");
    jdbc.execute("CREATE TABLE data_asset_version(id varchar(64),asset_id varchar(64),content_json longtext)");
    jdbc.execute("CREATE TABLE data_asset_record_projection(version_id varchar(64),record_key varchar(64),record_index int)");
    jdbc.execute("CREATE TABLE data_asset_record_usage(asset_id varchar(64),record_key varchar(64))");
    jdbc.execute("CREATE TABLE business_reuse_revision(record_id varchar(64),revision int,status varchar(32),supplement_json longtext,actor_id varchar(64),reason varchar(1000),create_time bigint)");
    jdbc.update("INSERT INTO data_asset VALUES('data','org',false)");jdbc.update("INSERT INTO data_asset_version VALUES('dv','data','[]')");jdbc.update("INSERT INTO data_asset_record_projection VALUES('dv','row',0)");
    var datasets=mock(DataAssetService.class);ReflectionTestUtils.setField(service,"dataAssets",datasets);
    when(datasets.versions("project","data")).thenReturn(List.of(Map.of("id","dv")));
    var request=new LinkedHashMap<String,Object>();
    request.put("sourceProjectId","project");request.put("sourceType","EXTERNAL_SESSION");request.put("sourceId","one");request.put("requestId","data-start");request.put("expectedRevision",0);request.put("status","RUNNING");
    request.put("knowledgeRefs",List.of(Map.of("assetId","asset","versionId","version","branchKey","save")));
    request.put("datasetRefs",List.of(Map.of("id","data","versionId","dv","recordKeys",List.of("row"),"usageStatus","UNUSED","reuseConditions","每次重新确认")));
    request.put("frozenStepKeys",List.of("save"));request.put("steps",List.of());
    var first=service.save(request);
    jdbc.update("INSERT INTO data_asset_record_usage VALUES('data','row')");
    request.put("recordId",first.get("recordId"));request.put("expectedRevision",1);request.put("revisionReason","完成本轮验证");request.put("requestId","data-finish");request.put("status","PASS");
    request.put("steps",List.of(Map.of("stepKey","save","attempt",1,"startedAt",1,"endedAt",2,"expectedSnapshot","保存成功","result","PASS")));
    assertEquals(2,service.save(request).get("revision"));
    assertTrue(service.detail("project",(String)first.get("recordId")).get("datasetRefs").toString().contains("UNUSED"));
  }
  @Test void v3OperationReferencesRetainIndependentRecordWithOptionalCheckpoint() {
    twoRealSessionRootsKeepIndependentInputsAndFixedKnowledgeEvidence();
    var knowledge=BusinessKnowledgeDocumentTests.fixture();
    String snapshot=io.metersphere.sdk.util.JSON.toJSONString(Map.of("schemaVersion","3.0","knowledge",knowledge));
    jdbc.update("UPDATE business_asset_version SET snapshot_json=?",snapshot);
    var request=new LinkedHashMap<String,Object>();
    request.put("sourceProjectId","project");request.put("sourceType","EXTERNAL_SESSION");request.put("sourceId","one");request.put("requestId","document-operation");request.put("expectedRevision",0);request.put("status","PASS");
    request.put("knowledgeRefs",List.of(Map.of("assetId","asset","versionId","version","branchKey","create")));
    request.put("frozenStepKeys",List.of("save"));
    request.put("steps",List.of(Map.of("stepKey","save","attempt",1,"startedAt",1,"endedAt",2,"expectedSnapshot","本次确认保存成功","result","PASS")));
    var result=service.save(request);assertEquals("PASS",result.get("status"));
    assertEquals(snapshot,jdbc.queryForObject("SELECT snapshot_json FROM business_asset_version",String.class));
    assertTrue(service.detail("project",(String)result.get("recordId")).get("knowledgeRefs").toString().contains("create"));
  }
  @Test void sameNamedStepsAcrossBranchesRequireBothCompositeIdentities() {
    twoRealSessionRootsKeepIndependentInputsAndFixedKnowledgeEvidence();
    jdbc.update("UPDATE business_asset_version SET snapshot_json=?","{\"knowledge\":{\"branches\":[{\"branchKey\":\"save\",\"steps\":[{\"stepKey\":\"save\",\"expectedCheckpoint\":\"保存成功\"}]},{\"branchKey\":\"other\",\"steps\":[{\"stepKey\":\"save\",\"expectedCheckpoint\":\"回查成功\"}]}]}}");
    var request=new LinkedHashMap<String,Object>();
    request.put("sourceProjectId","project");request.put("sourceType","EXTERNAL_SESSION");request.put("sourceId","one");request.put("requestId","composite");request.put("expectedRevision",0);request.put("status","PASS");
    request.put("knowledgeRefs",List.of(Map.of("assetId","asset","versionId","version","branchKey","save"),Map.of("assetId","asset","versionId","version","branchKey","other")));
    request.put("frozenStepKeys",List.of("[\"asset\",\"version\",\"save\",\"save\"]","[\"asset\",\"version\",\"other\",\"save\"]"));
    var first=new LinkedHashMap<String,Object>(Map.of("assetId","asset","versionId","version","branchKey","save","stepKey","save","attempt",1,"startedAt",1,"endedAt",2,"expectedSnapshot","保存成功","result","PASS"));
    var second=new LinkedHashMap<>(first);second.put("branchKey","other");
    request.put("steps",List.of(first));
    assertEquals("RECORD_STEPS_INCOMPLETE",assertThrows(BusinessGovernanceException.class,()->service.save(request)).code());
    request.put("steps",List.of(first,second));
    assertEquals("RECORD_EXPECTATION_MISMATCH",assertThrows(BusinessGovernanceException.class,()->service.save(request)).code());
    second.remove("expectedSnapshot");
    assertEquals("RECORD_VALIDATION_ERROR",assertThrows(BusinessGovernanceException.class,()->service.save(request)).code());
    second.put("expectedSnapshot","回查成功");
    var correctRefs=request.get("knowledgeRefs");
    request.put("knowledgeRefs",List.of(((List<?>)correctRefs).getFirst(),((List<?>)correctRefs).getFirst()));
    assertEquals("RECORD_VALIDATION_ERROR",assertThrows(BusinessGovernanceException.class,()->service.save(request)).code());
    request.put("knowledgeRefs",correctRefs);
    var receipt=service.save(request);assertEquals("PASS",receipt.get("status"));
    jdbc.update("INSERT INTO business_asset_reader VALUES('asset','other-user')");
    assertThrows(RuntimeException.class,()->service.detail("project",(String)receipt.get("recordId")));
    assertThrows(RuntimeException.class,()->service.save(request));
    request.put("requestId","new-denied");assertThrows(RuntimeException.class,()->service.save(request));
    assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));
  }
  @Test void deniedAuthorizationDoesNotTouchRecordTables() {
    when(global.authorize("project","BUSINESS_ASSET:WRITE")).thenThrow(AgentBusinessAccess.denied());
    assertThrows(RuntimeException.class,()->service.saveLegacy("project","asset","version","hash","fragment","request"));
    assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_operation",Integer.class));
  }
  @Test void actualRbacRejectsTaskWriteWithoutRoleBeforeReadingRoot() {
    sourceRbac();
    jdbc.update("DELETE FROM user_role_relation");
    assertThrows(RuntimeException.class,()->service.save(Map.of("sourceProjectId","project","sourceType","TASK","sourceId","execution","requestId","write")));
    assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record",Integer.class));
  }
  void sourceRbac() {
    jdbc.execute("CREATE TABLE IF NOT EXISTS user(id varchar(64),enable boolean,deleted boolean)");
    jdbc.execute("CREATE TABLE IF NOT EXISTS user_role_relation(user_id varchar(64),role_id varchar(64),source_id varchar(64))");
    jdbc.execute("CREATE TABLE IF NOT EXISTS user_role(id varchar(64),enabled boolean,type varchar(32))");
    jdbc.execute("CREATE TABLE IF NOT EXISTS user_role_permission(role_id varchar(64),permission_id varchar(128))");
    jdbc.execute("CREATE TABLE IF NOT EXISTS project(id varchar(64),organization_id varchar(64))");
    jdbc.update("INSERT INTO user VALUES('actor',true,false)");
    jdbc.update("INSERT INTO user_role VALUES('admin',true,'SYSTEM')");
    jdbc.update("INSERT INTO user_role_relation VALUES('actor','admin','system')");
  }
  void record(String type,String source) {
    jdbc.update("INSERT INTO business_reuse_record VALUES('record','org','project',?,?,'PASS',1,'{}',NULL,'actor',1,1)",type,source);
  }
  @Test void taskReadsExactAttemptNotCurrentTaskAttempt() {
    sourceRbac();
    jdbc.execute("CREATE TABLE ai_execution_task(id varchar(64),project_id varchar(64))");
    jdbc.execute("CREATE TABLE ai_execution_attempt(id varchar(64),task_id varchar(64),status varchar(32),start_time bigint,finish_time bigint)");
    jdbc.execute("CREATE TABLE ai_execution_step_result(execution_id varchar(64),step_id varchar(64),attempt int,status varchar(32),input_snapshot varchar(100),output_summary varchar(100),assertion_result varchar(100),error_code varchar(32),artifact_ids varchar(100),started_at bigint,finished_at bigint,create_time bigint)");
    jdbc.update("INSERT INTO ai_execution_task VALUES('task','project')");
    jdbc.update("INSERT INTO ai_execution_attempt VALUES('old','task','FAILED',1,2),('current','task','SUCCEEDED',3,4)");
    jdbc.update("INSERT INTO ai_execution_step_result(execution_id,step_id,attempt,status,create_time) VALUES('old','step',1,'FAIL',1),('current','other',1,'PASS',2)");
    record("TASK","old");
    var facts=(Map<?,?>)service.detail("project","record").get("facts");
    assertEquals("old",facts.get("id")); assertEquals("FAILED",facts.get("status"));
    assertEquals(1,((List<?>)facts.get("steps")).size());
  }
  @Test void submissionUsesOriginalResultAndRejectsAttemptToOverrideFacts() {
    sourceRbac();
    jdbc.execute("CREATE TABLE functional_case(id varchar(64),project_id varchar(64),deleted boolean)");
    jdbc.execute("CREATE TABLE agent_case_submission(id varchar(64),project_id varchar(64),case_id varchar(64),result varchar(32),facts varchar(1000))");
    jdbc.update("INSERT INTO functional_case VALUES('case','project',false)");
    jdbc.update("INSERT INTO agent_case_submission VALUES('submission','project','case','FAIL','{\"observed\":\"original\"}')");
    record("SUBMISSION","submission");
    assertEquals("FAIL",((Map<?,?>)service.detail("project","record").get("facts")).get("status"));
    assertThrows(BusinessGovernanceException.class,()->service.save(Map.of("sourceProjectId","project","sourceType","SUBMISSION","sourceId","submission","requestId","req","status","PASS","actualInputs",Map.of("fake",true))));
    jdbc.update("DELETE FROM user_role_relation");
    assertThrows(RuntimeException.class,()->service.detail("project","record"));
  }
  @Test void externalRootChecksSessionOwnerOnWriteAndReadsOriginalMonitor() {
    sourceRbac();
    jdbc.execute("CREATE TABLE external_executor_session(id varchar(64),project_id varchar(64),actor_id varchar(64),token_id varchar(64),status varchar(32))");
    jdbc.update("INSERT INTO external_executor_session VALUES('session','project','different','token','RUNNING')");
    when(external.monitor("project","session")).thenReturn(Map.of("events",List.of(Map.of("type","START"))));
    record("EXTERNAL_SESSION","session");
    assertEquals(List.of(Map.of("type","START")),((Map<?,?>)service.detail("project","record").get("facts")).get("events"));
    assertThrows(RuntimeException.class,()->service.save(Map.of("sourceProjectId","project","sourceType","EXTERNAL_SESSION","sourceId","session","requestId","req")));
  }
  @Test void submissionEvidenceReturnsRealCatalogBytesAndRejectsUnlinkedId() {
    submissionUsesOriginalResultAndRejectsAttemptToOverrideFacts();
    jdbc.update("INSERT INTO user_role_relation VALUES('actor','admin','system')");
    jdbc.execute("CREATE TABLE agent_case_submission_evidence(submission_id varchar(64),evidence_id varchar(64))");
    jdbc.update("INSERT INTO agent_case_submission_evidence VALUES('submission','image')");
    jdbc.update("UPDATE business_reuse_record SET refs_json='{\"evidenceRefs\":[{\"sourceType\":\"SUBMISSION\",\"evidenceId\":\"image\"}]}'");
    when(catalog.content("project","PERSONAL:image")).thenReturn(new EvidenceCatalogService.Content("image.png","image/png",new byte[]{1,2,3}));
    assertEquals("AQID",service.evidence("project","record","image").get("content"));
    verify(catalog).content("project","PERSONAL:image");
    assertThrows(RuntimeException.class,()->service.evidence("project","record","other"));
  }
 @Test void ordinaryExternalRecordsDoNotNeedKeyAndOldEncryptedSupplementsRemainReadable() {
  ReflectionTestUtils.setField(service,"cipher",new AgentFactCipher());twoRealSessionRootsKeepIndependentInputsAndFixedKnowledgeEvidence();
  var oldCipher=new AgentFactCipher();ReflectionTestUtils.setField(oldCipher,"encodedKey",Base64.getEncoder().encodeToString(new byte[32]));
  String id=jdbc.queryForObject("SELECT record_id FROM business_reuse_operation WHERE request_id='save-one'",String.class);String ordinary=jdbc.queryForObject("SELECT supplement_json FROM business_reuse_record WHERE id=?",String.class,id);assertFalse(ordinary.startsWith("factenc:"));
  jdbc.update("UPDATE business_reuse_record SET supplement_json=? WHERE id=?",oldCipher.protectAll(ordinary),id);ReflectionTestUtils.setField(service,"cipher",oldCipher);assertTrue(service.detail("project",id).toString().contains("activity-one"));
 }
}
