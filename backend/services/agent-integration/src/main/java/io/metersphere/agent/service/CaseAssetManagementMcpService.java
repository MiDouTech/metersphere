package io.metersphere.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.dto.CaseAssetBatchRequest;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.security.AgentTokenProjectAccess;
import io.metersphere.functional.asset.dto.*;
import io.metersphere.functional.asset.service.*;
import io.metersphere.functional.hub.dto.DefaultHubCaseImportRequest;
import io.metersphere.functional.request.*;
import io.metersphere.functional.service.*;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.utils.SessionUtils;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Organization role checks precede every native call and every committed receipt replay. */
@Service
public class CaseAssetManagementMcpService {
 @org.springframework.beans.factory.annotation.Value("${agent.mcp.business-writes-enabled:true}")
 private boolean writesEnabled=true;
 public static final Set<String> READS=Set.of("template","catalog_list","case_list","reuse_search","case_options","case_detail","case_references","systems","history_job","history_latest","sync_status","sync_failures","file_import_job","file_import_latest","file_import_errors","import_result","batch_get","batch_latest","attachment_download","export_columns","export_status","export_download");
 public static final Set<String> WRITES=Set.of("catalog_create","catalog_update","catalog_delete","catalog_pin","history_start","history_retry","case_create","case_update","case_delete","system_create","system_update","system_delete","module_create","module_update","module_delete","classify","sync_reconcile","sync_retry","attachment_upload","attachment_delete","import_excel","import_xmind","import_to_project","batch_create","batch_advance","batch_retry","export_start");
 private final CaseAssetService assets; private final CaseAssetSystemService systems; private final CaseAssetBatchService batches;
 private final GlobalAssetAccess global; private final AgentOperationExecutor operations; private final JdbcTemplate jdbc;
 private final ObjectMapper mapper; private final jakarta.validation.Validator validator;
 @jakarta.annotation.Resource private AgentBusinessAccess business;
 @jakarta.annotation.Resource private CaseAssetTemplateService templates;
 private final CaseAssetExportAccess exportAccess; private final FunctionalCaseFileService exportFiles; private final FunctionalCaseExportTaskService exportTasks;
 public CaseAssetManagementMcpService(CaseAssetService assets,CaseAssetSystemService systems,CaseAssetBatchService batches,GlobalAssetAccess global,AgentOperationExecutor operations,JdbcTemplate jdbc,ObjectMapper mapper,jakarta.validation.Validator validator,CaseAssetExportAccess exportAccess,FunctionalCaseFileService exportFiles,FunctionalCaseExportTaskService exportTasks) {
  this.assets=assets;this.systems=systems;this.batches=batches;this.global=global;this.operations=operations;this.jdbc=jdbc;this.mapper=mapper;this.validator=validator;this.exportAccess=exportAccess;this.exportFiles=exportFiles;this.exportTasks=exportTasks;
 }
 public Object execute(Map<String,Object> args) {
  String project=text(args,"sourceProjectId"),action=text(args,"action");
  if(!READS.contains(action)&&!WRITES.contains(action))throw invalid();
  var scope=authorize(args);
  var user=SessionUtils.getUser();
  if(user==null || !scope.actorId().equals(user.getId()) || AgentTokenContext.get()==null)throw AgentBusinessAccess.denied();
  String previous=SessionUtils.getCurrentOrganizationId();SessionUtils.setCurrentOrganizationId(scope.organizationId());
  try {
   if(READS.contains(action))return dispatch(args);
   if(!Boolean.TRUE.equals(args.get("confirm")))throw new MSException("操作需要明确确认");
   var canonical=new LinkedHashMap<>(args);canonical.put("organizationId",scope.organizationId());
   return operations.execute("case_asset.manage."+action,text(args,"requestId"),canonical,Map.class,()->authorize(args),()->{if(!writesEnabled)throw new MSException("MCP_BUSINESS_WRITE_DISABLED");return envelope(dispatch(args));});
  } finally {SessionUtils.clearCurrentOrganizationId();if(previous!=null)SessionUtils.setCurrentOrganizationId(previous);}
 }
 private GlobalAssetAccess.Scope authorize(Map<String,Object> args) {
  String project=text(args,"sourceProjectId"),action=text(args,"action");
  global.authorize(project,"CASE_ASSET:READ");
  String permission=permission(action,args);
  var scope=global.authorize(project,permission);
  Object data=args.get("data");if(data instanceof Map<?,?> d && d.get("targetProjectId") instanceof String target && !target.isBlank()) {
   if(!AgentTokenProjectAccess.allows(AgentTokenContext.get(),target) || !scope.organizationId().equals(global.context(target).organizationId()))throw AgentBusinessAccess.denied();
   boolean canImport=business.userHasPermission(scope.actorId(),target,"FUNCTIONAL_CASE:READ+IMPORT") || business.userHasPermission(scope.actorId(),target,"FUNCTIONAL_CASE:READ+ADD");
   if(!canImport)throw AgentBusinessAccess.denied();
   if("AI_EXECUTION".equals(d.get("scene"))&&!business.userHasPermission(scope.actorId(),target,"AI_EXECUTION:RUN"))throw AgentBusinessAccess.denied();
  }
  if(action.equals("case_update") && data instanceof Map<?,?> d && "WRITE_BACK".equals(d.get("sourceEditMode"))) {
   var sources=jdbc.queryForList("SELECT project_id FROM functional_case WHERE id=? AND deleted=0",String.class,d.get("sourceCaseId"));
   if(sources.size()!=1)throw AgentBusinessAccess.denied();
   business.project(sources.getFirst(),"FUNCTIONAL_CASE:READ+UPDATE",true);
  }
  if(action.equals("history_start") || action.equals("history_retry")) {
   var projects=action.equals("history_start")?jdbc.queryForList("SELECT id FROM project WHERE organization_id=? AND deleted=0",String.class,scope.organizationId()):jdbc.queryForList("SELECT i.project_id FROM case_asset_history_sync_item i JOIN case_asset_history_sync_job j ON j.id=i.job_id WHERE j.id=? AND j.organization_id=?",String.class,text(args,"id"),scope.organizationId());
   for(String p:projects)business.project(p,"FUNCTIONAL_CASE:READ",false);
  }
  if(Set.of("export_status","export_download").contains(action)) {
   var payloads=jdbc.queryForList("SELECT request_payload FROM export_task WHERE id=? AND create_user=? AND type='CASE'",String.class,text(args,"id"),scope.actorId());
   if(payloads.size()!=1)throw AgentBusinessAccess.denied();
   try {String exportCatalog=mapper.readValue(payloads.getFirst(),FunctionalCaseExportRequest.class).getAssetCatalogId();
    if(exportCatalog==null||jdbc.queryForObject("SELECT COUNT(*) FROM case_asset_catalog WHERE id=? AND organization_id=?",Long.class,exportCatalog,scope.organizationId())!=1)throw AgentBusinessAccess.denied();
   }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw invalid();}
  }
  String catalog=optional(args,"catalogId");if(catalog==null && data instanceof Map<?,?> d && d.get("catalogId") instanceof String c)catalog=c;
  if(catalog==null && action.equals("catalog_update") && data instanceof Map<?,?> d && d.get("id") instanceof String c)catalog=c;
  if(action.startsWith("system_") || action.startsWith("module_")) {
   String system=action.startsWith("module_")?optional(args,"systemId"):optional(args,"id");
   if(system!=null) {
    var owners=jdbc.queryForList("SELECT workspace_id FROM functional_business_system WHERE id=?",String.class,system);
    if(!owners.isEmpty() && !scope.organizationId().equals(owners.getFirst()))throw AgentBusinessAccess.denied();
   }
  }
  if(catalog!=null && jdbc.queryForObject("SELECT COUNT(*) FROM case_asset_catalog WHERE id=? AND organization_id=?",Long.class,catalog,scope.organizationId())!=1)throw AgentBusinessAccess.denied();
  if(catalog!=null && Set.of("sync_reconcile","sync_retry").contains(action)) {
   var sources=jdbc.queryForList("SELECT source_project_id FROM case_asset_catalog WHERE id=? AND source_project_id IS NOT NULL",String.class,catalog);
   for(String source:sources)if(!source.isBlank())business.project(source,"FUNCTIONAL_CASE:READ",false);
  }
  if(action.equals("batch_latest")) {
   var jobs=jdbc.queryForList("SELECT request_json FROM case_asset_batch_job WHERE organization_id=? AND user_id=? ORDER BY create_time DESC LIMIT 1",String.class,scope.organizationId(),scope.actorId());
   if(!jobs.isEmpty())try {global.authorize(project,batchPermission(mapper.readValue(jobs.getFirst(),Map.class)));}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw invalid();}
  }
  if(Set.of("batch_get","batch_advance","batch_retry").contains(action)) {
   var jobs=jdbc.queryForList("SELECT request_json FROM case_asset_batch_job WHERE id=? AND organization_id=? AND user_id=?",String.class,text(args,"id"),scope.organizationId(),scope.actorId());
   if(jobs.size()!=1)throw AgentBusinessAccess.denied();
   try {var request=mapper.readValue(jobs.getFirst(),Map.class);global.authorize(project,batchPermission(request));if("WRITE_BACK".equals(request.get("sourceEditMode")))authorizeBatchSources(text(args,"id"),scope);}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw invalid();}
  }
  return scope;
 }
 private void authorizeBatchSources(String job,GlobalAssetAccess.Scope scope) {
  var sources=jdbc.queryForList("SELECT DISTINCT f.project_id FROM case_asset_batch_item i JOIN default_hub_case_map m ON m.hub_case_id=i.case_id JOIN functional_case f ON f.id=m.biz_case_id WHERE i.job_id=? UNION SELECT DISTINCT r.source_project_id FROM case_asset_batch_item i JOIN case_asset_source_relation r ON r.asset_case_id=i.case_id WHERE i.job_id=?",String.class,job,job);
  for(String p:sources){if(!scope.organizationId().equals(global.context(p).organizationId()))throw AgentBusinessAccess.denied();business.project(p,"FUNCTIONAL_CASE:READ+UPDATE",true);}
 }
 private String permission(String action,Map<String,Object> args) {
  if(Set.of("batch_advance","batch_retry").contains(action))return "CASE_ASSET:READ";
  if(action.equals("attachment_delete"))return "CASE_ASSET:READ+UPDATE";
  if(action.startsWith("export_"))return "CASE_ASSET:READ+EXPORT";
  if(READS.contains(action))return "CASE_ASSET:READ";
  if(action.equals("batch_create"))return batchPermission(data(args));
  if(action.endsWith("_create") || action.equals("history_start") || action.equals("history_retry"))return "CASE_ASSET:READ+ADD";
  if(action.endsWith("_delete"))return "CASE_ASSET:READ+DELETE";
  if(action.startsWith("import_"))return "CASE_ASSET:READ+IMPORT";
  return "CASE_ASSET:READ+UPDATE";
 }
 private String batchPermission(Map<?,?> data) {return switch(Objects.toString(data.get("action"),"")){case "DELETE"->"CASE_ASSET:READ+DELETE";case "CATEGORY"->"TEST_ASSET_CATEGORY:ASSIGN";case "PRIORITY","TAGS"->"CASE_ASSET:READ+UPDATE";default->throw invalid();};}
 private static String searchTerm(String raw) {
  String term=raw.strip();
  if(term.isEmpty() || term.length()>255)throw invalid();
  return term;
 }

 private static Map<?,?> exactDirectory(Object rows,String name,String parent) {
  if(!(rows instanceof List<?> entries))throw invalid();
  Map<?,?> match=null;
  for(Object entry:entries) {
   if(!(entry instanceof Map<?,?> row) || !name.equals(row.get("name")))continue;
   if(parent!=null && !parent.equals(row.get("parentId")))continue;
   if(match!=null)throw new BusinessGovernanceException("CASE_ASSET_DIRECTORY_CONFLICT","名称重复，请通过 systems 核对目录并指定完整模块路径");
   match=row;
  }
  if(match==null)throw new BusinessGovernanceException("CASE_ASSET_DIRECTORY_NOT_FOUND","未找到对应平台或模块，请通过 systems 核对目录");
  return match;
 }

 private Object reuseSearch(Map<String,Object> args,Map<String,Object> data) {
  if(!Set.of("sourceProjectId","action","data","page","pageSize").containsAll(args.keySet())
      || !Set.of("platform","module","modulePath","keyword").containsAll(data.keySet())
      || (data.containsKey("module") && data.containsKey("modulePath")))throw invalid();
  int page=number(args,"page",1),size=number(args,"pageSize",10);
  if(page<1 || size<5 || size>100 || page>Integer.MAX_VALUE/size)throw invalid();
  String platform=searchTerm(text(data,"platform"));
  var query=new HashMap<String,Object>();
  query.put("dimension","SYSTEM");
  query.put("current",page);
  query.put("pageSize",size);
  if(data.containsKey("keyword"))query.put("keyword",searchTerm(text(data,"keyword")));
  var system=exactDirectory(systems.list().get("systems"),platform,null);
  query.put("systemId",system.get("id"));
  if(data.containsKey("module")) {
   var module=exactDirectory(system.get("modules"),searchTerm(text(data,"module")),null);
   query.put("systemModuleId",module.get("id"));
  } else if(data.containsKey("modulePath")) {
   var path=strings(data,"modulePath");
   if(path.isEmpty() || path.size()>64)throw invalid();
   String parent="NONE";
   for(String name:path)parent=(String)exactDirectory(system.get("modules"),searchTerm(name),parent).get("id");
   query.put("systemModuleId",parent);
  }
  var results=assets.pageCases(dto(query,CaseAssetPageRequest.class));
  var candidates=results.getList().stream().map(row->Map.of(
      "id",row.getId(),"name",row.getName(),"catalogId",row.getAssetCatalogId(),
      "catalogName",row.getAssetCatalogName())).toList();
  return Map.of("list",candidates,"total",results.getTotal(),"page",page,"pageSize",size);
 }

 private Object dispatch(Map<String,Object> a) {
  String action=text(a,"action"),id=optional(a,"id"),catalog=optional(a,"catalogId");
  Map<String,Object> d=data(a);
  return switch(action) {
   case "template"->{if(number(a,"offset",0)!=0)throw invalid();var template=templates.templateForTool(text(a,"sourceProjectId"),text(a,"catalogId"),text(a,"type"));yield Map.of("base64",Base64.getEncoder().encodeToString(template.bytes()),"fileName",template.fileName(),"contentType",template.contentType(),"total",template.bytes().length,"complete",true,"sha256",org.apache.commons.codec.digest.DigestUtils.sha256Hex(template.bytes()));}
   case "catalog_list"->assets.pageCatalogs(dto(d,CaseAssetCatalogPageRequest.class));
   case "catalog_create"->assets.createCatalog(dto(d,CaseAssetCatalogRequest.class));
   case "catalog_update"->assets.updateCatalog(dto(d,CaseAssetCatalogRequest.class));
   case "catalog_delete"->{assets.deleteCatalog(text(a,"catalogId"));yield done();}
   case "catalog_pin"->{if(!(a.get("pinned") instanceof Boolean b))throw invalid();assets.pinCatalog(text(a,"catalogId"),b);yield done();}
   case "history_start"->assets.backfillProjectCatalogs();
   case "history_job"->assets.getHistorySyncJob(text(a,"id"));
   case "history_latest"->assets.getLatestHistorySyncJob();
   case "history_retry"->assets.retryHistorySyncJob(text(a,"id"));
   case "reuse_search"->reuseSearch(a,d);
   case "case_list"->assets.pageCases(dto(d,CaseAssetPageRequest.class));
   case "case_options"->assets.caseOptions(strings(d,"ids"),optional(d,"targetProjectId"),optional(d,"scene"));
   case "case_detail"->assets.detail(text(a,"catalogId"),text(a,"id"));
   case "case_references"->assets.referencedProjects(text(a,"catalogId"),text(a,"id"),number(a,"page",1),number(a,"pageSize",20));
   case "case_create"->assets.addCase(dto(d,CaseAssetSaveRequest.class));
   case "case_update"->assets.updateCase(dto(d,CaseAssetSaveRequest.class));
   case "case_delete"->{assets.deleteCase(text(a,"catalogId"),text(a,"id"));yield done();}
   case "systems"->systems.list();
   case "system_create"->systems.saveSystem(null,dto(d,CaseAssetSystemRequest.class));
   case "system_update"->systems.saveSystem(text(a,"id"),dto(d,CaseAssetSystemRequest.class));
   case "system_delete"->{systems.deleteSystem(text(a,"id"));yield done();}
   case "module_create"->systems.saveModule(text(a,"systemId"),null,dto(d,CaseAssetSystemRequest.class));
   case "module_update"->systems.saveModule(text(a,"systemId"),text(a,"id"),dto(d,CaseAssetSystemRequest.class));
   case "module_delete"->{systems.deleteModule(text(a,"systemId"),text(a,"id"));yield done();}
   case "classify"->systems.classify(dto(d,CaseAssetSystemRequest.class));
   case "sync_status"->assets.syncStatus(text(a,"catalogId"));
   case "sync_failures"->assets.syncFailures(text(a,"catalogId"));
   case "sync_reconcile"->assets.reconcileMissing(text(a,"catalogId"));
   case "sync_retry"->{assets.retrySyncFailure(text(a,"catalogId"),text(a,"id"));yield done();}
   case "attachment_upload"->{assets.uploadAttachment(text(a,"catalogId"),text(a,"id"),upload(a));yield done();}
   case "attachment_delete"->{assets.deleteAttachment(text(a,"catalogId"),text(a,"id"),text(a,"fileId"),!Boolean.FALSE.equals(a.get("local")));yield done();}
   case "attachment_download"->{try {yield chunk(assets.downloadAttachment(text(a,"catalogId"),text(a,"id"),text(a,"fileId"),!Boolean.FALSE.equals(a.get("local"))).getBody(),a);}catch(Exception e){throw e instanceof RuntimeException r?r:new MSException("附件暂时无法读取");}}
   case "import_excel"->assets.importExcel(text(a,"catalogId"),dto(d,FunctionalCaseImportRequest.class),upload(a));
   case "import_xmind"->assets.importXMind(text(a,"catalogId"),dto(d,FunctionalCaseImportRequest.class),upload(a));
   case "file_import_job"->assets.fileImportJob(text(a,"id"));
   case "file_import_latest"->assets.latestFileImportJob(text(a,"catalogId"));
   case "file_import_errors"->chunk(assets.downloadFileImportErrors(text(a,"id")).getBody(),a);
   case "import_to_project"->assets.importToProject(dto(d,DefaultHubCaseImportRequest.class));
   case "import_result"->assets.importResult(text(a,"id"));
   case "batch_create"-> {var request=dto(d,CaseAssetBatchRequest.class);if(!text(a,"requestId").equals(request.getRequestId()))throw invalid();yield batches.create(request);}
   case "batch_get"->batches.get(text(a,"id"));
   case "batch_latest"->batches.latest();
   case "batch_advance"->batches.advance(text(a,"id"));
   case "batch_retry"->batches.retry(text(a,"id"));
   case "export_columns"->{var c=exportAccess.catalog(text(a,"catalogId"));exportAccess.authorizeCatalog(text(a,"catalogId"),SessionUtils.getUserId());yield exportFiles.getExportColumns((String)c.get("projectId"));}
   case "export_start"->{var c=exportAccess.catalog(text(a,"catalogId"));var request=dto(d,FunctionalCaseExportRequest.class);request.setAssetCatalogId(text(a,"catalogId"));request.setProjectId((String)c.get("projectId"));request.setRequestId(text(a,"requestId"));request.setModuleIds(null);exportAccess.authorize(request,SessionUtils.getUserId());String task=exportFiles.export(SessionUtils.getUserId(),request,(String)c.get("organizationId"));yield exportTasks.get(task,SessionUtils.getUserId());}
   case "export_status"->exportTasks.get(text(a,"id"),SessionUtils.getUserId());
   case "export_download"->{var task=exportTasks.get(text(a,"id"),SessionUtils.getUserId());try(var stream=exportFiles.downloadFile(task.getProjectId(),task.getFileId(),SessionUtils.getUserId()).getBody().getInputStream()){int offset=number(a,"offset",0),size=number(a,"chunkSize",65536);if(offset<0||size<1||size>65536)throw invalid();stream.skipNBytes(offset);byte[] bytes=stream.readNBytes(size+1);boolean complete=bytes.length<=size;yield Map.of("base64",Base64.getEncoder().encodeToString(Arrays.copyOf(bytes,Math.min(bytes.length,size))),"offset",offset,"nextOffset",offset+Math.min(bytes.length,size),"complete",complete);}catch(Exception e){throw new MSException("导出文件暂时无法读取");}}
   default->throw invalid();
  };
 }
 private org.springframework.web.multipart.MultipartFile upload(Map<String,Object> a) {
  String encoded=text(a,"base64");if(encoded.length()>41943040)throw invalid();byte[] bytes;try{bytes=Base64.getDecoder().decode(encoded);}catch(IllegalArgumentException e){throw invalid();}
  if(bytes.length>30*1024*1024)throw invalid();String filename=text(a,"fileName");if(filename.contains("/")||filename.contains("\\"))throw invalid();
  return new org.springframework.web.multipart.MultipartFile(){public String getName(){return "file";}public String getOriginalFilename(){return filename;}public String getContentType(){return "application/octet-stream";}public boolean isEmpty(){return bytes.length==0;}public long getSize(){return bytes.length;}public byte[] getBytes(){return bytes.clone();}public java.io.InputStream getInputStream(){return new java.io.ByteArrayInputStream(bytes);}public void transferTo(java.io.File destination)throws java.io.IOException{java.nio.file.Files.write(destination.toPath(),bytes);}};
 }
 private Map<String,Object> chunk(byte[] bytes,Map<String,Object>a){if(bytes==null)throw invalid();int offset=number(a,"offset",0),size=number(a,"chunkSize",65536);if(offset<0||offset>bytes.length||size<1||size>65536)throw invalid();int end=Math.min(offset+size,bytes.length);return Map.of("base64",Base64.getEncoder().encodeToString(Arrays.copyOfRange(bytes,offset,end)),"offset",offset,"nextOffset",end,"total",bytes.length,"complete",end==bytes.length);}
 private <T>T dto(Map<String,Object> data,Class<T> type){T value;try{value=mapper.convertValue(data,type);}catch(IllegalArgumentException e){throw invalid();}if(!validator.validate(value).isEmpty())throw invalid();return value;}
 private Map<String,Object> envelope(Object value){return Map.of("result",value==null?done():value);}
 private static Map<String,Object> done(){return Map.of("success",true);}
 @SuppressWarnings("unchecked") private static Map<String,Object> data(Map<String,Object>a){return a.get("data") instanceof Map<?,?> d?(Map<String,Object>)d:Map.of();}
 private static List<String> strings(Map<String,Object>a,String key){if(!(a.get(key) instanceof List<?> list)||list.size()>1000||list.stream().anyMatch(v->!(v instanceof String)))throw invalid();return (List<String>)(List<?>)list;}
 private static String text(Map<String,Object>a,String key){String s=optional(a,key);if(s==null||s.isBlank())throw invalid();return s;}
 private static String optional(Map<String,Object>a,String key){return a.get(key) instanceof String s?s:null;}
 private static int number(Map<String,Object>a,String key,int fallback){if(!a.containsKey(key))return fallback;if(!(a.get(key) instanceof Number n)||n.doubleValue()!=n.intValue())throw invalid();return n.intValue();}
 private static MSException invalid(){return new MSException("AGENT_VALIDATION_ERROR");}
}
