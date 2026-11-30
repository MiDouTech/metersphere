package io.metersphere.agent.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.metersphere.agent.dto.*;
import io.metersphere.sdk.exception.MSException;
import java.util.*;
import org.springframework.stereotype.Service;
@Service
public class TestAssetGovernanceMcpService {
 @org.springframework.beans.factory.annotation.Value("${agent.mcp.business-writes-enabled:true}")
 private boolean writesEnabled=true;
 @jakarta.annotation.Resource private AgentBusinessAccess businessAccess;
 @jakarta.annotation.Resource private AssetImportGuidanceService importGuidance;
 @jakarta.annotation.Resource private TestAssetCatalogService catalog;
 @jakarta.annotation.Resource private org.springframework.jdbc.core.JdbcTemplate jdbc;
 private final TestAssetGovernanceService governance;private final GlobalAssetCatalogService globalCatalog;private final GlobalAssetAccess global;private final AgentOperationExecutor operations;private final ObjectMapper mapper;private final jakarta.validation.Validator validator;
 public TestAssetGovernanceMcpService(TestAssetGovernanceService governance,GlobalAssetCatalogService globalCatalog,GlobalAssetAccess global,AgentOperationExecutor operations,ObjectMapper mapper,jakarta.validation.Validator validator){this.governance=governance;this.globalCatalog=globalCatalog;this.global=global;this.operations=operations;this.mapper=mapper;this.validator=validator;}
 public Object execute(Map<String,Object> args){String project=text(args,"sourceProjectId"),action=text(args,"action");global.context(project);
  if(action.equals("import_guidance"))return importGuidance.guidance();
  return governance.withTokenContext(project,()->{
   if(action.equals("categories")){requireAssetRead(project);return governance.tree((String)args.get("keyword"));}
   if(action.equals("global_catalog"))return globalCatalog.catalog(project,text(args,"assetType"),(String)args.get("keyword"),(String)args.get("status"),args.get("updatedAfter") instanceof Number n?n.longValue():null,(List<String>)args.get("creationSources"),(String)args.get("categoryId"),Boolean.TRUE.equals(args.get("includeDescendants")),number(args,"page",1),number(args,"pageSize",20));
   if(action.equals("global_versions"))return globalCatalog.versions(project,(String)args.get("assetType"),(String)args.get("id"),(String)args.get("keyword"),(List<String>)args.get("creationSources"),(String)args.get("categoryId"),Boolean.TRUE.equals(args.get("includeDescendants")),number(args,"page",1),number(args,"pageSize",20));
   if(action.equals("metadata"))return governance.metadata(project,text(args,"assetType"),text(args,"id"));
   String permission=switch(action){case "category_create","category_update","category_delete","category_reorder"->"TEST_ASSET_CATEGORY:MANAGE";case "assign","batch_assign"->"TEST_ASSET_CATEGORY:ASSIGN";case "source_governance"->"TEST_ASSET_SOURCE:GOVERN";case "publish_version","deprecate_version"->"TEST_ASSET_VERSION:MANAGE";default->throw new MSException("AGENT_VALIDATION_ERROR");};
   if(!Boolean.TRUE.equals(args.get("confirm")))throw new MSException("操作需要明确确认");
   var identity=global.context(project);var receiptArgs=new LinkedHashMap<>(args);receiptArgs.put("_replayOrganization",identity.organizationId());receiptArgs.put("_replayActor",identity.actorId());
   return operations.execute("test_asset.governance."+action,text(args,"requestId"),receiptArgs,Map.class,()->authorizeReplay(project,permission,action,args),()->{
    if(!writesEnabled)throw new MSException("MCP_BUSINESS_WRITE_DISABLED");
    Object result=switch(action){
     case "publish_version"->catalog.sourcePublishAsset(project,targetProject(project,args),text(args,"assetType"),text(args,"id"));
     case "deprecate_version"->catalog.sourceDeprecateVersion(project,targetProject(project,args),text(args,"versionId"),text(args,"assetType"),text(args,"id"));
     case "category_create"->governance.create(body(args,TestAssetCategorySaveRequest.class,project));
     case "category_update"->governance.update(text(args,"id"),body(args,TestAssetCategorySaveRequest.class,project));
     case "category_delete"->{governance.delete(text(args,"id"),body(args,TestAssetCategoryDeleteRequest.class,project));yield Map.of("deleted",true);}
     case "category_reorder"->{governance.reorder(body(args,TestAssetCategoryReorderRequest.class,project));yield Map.of("reordered",true);}
     case "assign"->governance.assign(text(args,"assetType"),text(args,"id"),body(args,TestAssetCategoryAssignRequest.class,project));
     case "batch_assign"->governance.batchAssign(body(args,TestAssetBatchAssignRequest.class,project));
     case "source_governance"->governance.governSource(body(args,TestAssetSourceGovernanceRequest.class,project));
     default->throw new MSException("AGENT_VALIDATION_ERROR");};
    return Map.of("result",result);
   });
  });
 }
 private String targetProject(String context,Map<String,Object> args){
  String target=args.containsKey("projectId")?text(args,"projectId"):context;
  if(!global.context(context).organizationId().equals(global.context(target).organizationId()))throw AgentBusinessAccess.denied();
  return target;
 }
 private void requireAssetRead(String project){
  for(String permission:List.of("BUSINESS_ASSET:READ","CASE_ASSET:READ","TEST_DATA_ASSET:READ","SHARED_CONFIGURATION:READ")){
   try{global.authorize(project,permission);return;}catch(MSException denied){if(!"AGENT_RESOURCE_NOT_ACCESSIBLE".equals(denied.getMessage()))throw denied;}
  }
  throw AgentBusinessAccess.denied();
 }
 private void authorizeReplay(String project,String permission,String action,Map<String,Object> args){
  if(Set.of("publish_version","deprecate_version").contains(action)){
   String target=targetProject(project,args),type=text(args,"assetType"),id=text(args,"id");
   businessAccess.project(target,"TEST_ASSET_VERSION:MANAGE",true);
   catalog.sourceDetail(project,target,type,id);
   if(action.equals("deprecate_version")){
    var version=catalog.sourceVersion(project,target,text(args,"versionId"));
    if(!type.equals(version.getAssetType())||!id.equals(version.getAssetId()))throw AgentBusinessAccess.denied();
   }
   return;
  }
  var scope=global.authorize(project,permission);
  if(Set.of("category_update","category_delete").contains(action)){
   Long count=jdbc.queryForObject("SELECT COUNT(*) FROM test_asset_category WHERE id=? AND organization_id=?",Long.class,text(args,"id"),scope.organizationId());if(count==null||count!=1)throw AgentBusinessAccess.denied();
  }
  if(action.equals("assign"))catalog.detail(project,text(args,"assetType"),text(args,"id"));
  if(args.get("data") instanceof Map<?,?> data){
   if(action.equals("source_governance")){if(data.containsKey("projectId")&&!project.equals(data.get("projectId")))throw AgentBusinessAccess.denied();catalog.detail(project,Objects.toString(data.get("assetType"),""),Objects.toString(data.get("assetId"),""));}
   if(action.equals("batch_assign") && data.get("items") instanceof List<?> items){for(Object item:items){if(!(item instanceof Map<?,?> row)||!(row.get("projectId") instanceof String rowProject)||!scope.organizationId().equals(global.context(rowProject).organizationId()))throw AgentBusinessAccess.denied();catalog.detail(rowProject,Objects.toString(row.get("assetType"),""),Objects.toString(row.get("assetId"),""));}}
  }
 }
 private <T>T body(Map<String,Object> args,Class<T> type,String project){if(!(args.get("data") instanceof Map<?,?> raw))throw new MSException("AGENT_VALIDATION_ERROR");var data=new LinkedHashMap<String,Object>((Map<String,Object>)raw);if(data.containsKey("projectId")&&!project.equals(data.get("projectId")))throw new MSException("AGENT_VALIDATION_ERROR");if(Set.of(TestAssetCategoryAssignRequest.class,TestAssetSourceGovernanceRequest.class).contains(type))data.put("projectId",project);
 if(type==TestAssetBatchAssignRequest.class && data.get("items") instanceof List<?> items){if(items.size()>100)throw new MSException("AGENT_VALIDATION_ERROR");for(Object item:items){if(!(item instanceof Map<?,?> row)||!(row.get("projectId") instanceof String rowProject)||!global.context(project).organizationId().equals(global.context(rowProject).organizationId()))throw new MSException("AGENT_VALIDATION_ERROR");}}
 T value=mapper.convertValue(data,type);if(!validator.validate(value).isEmpty())throw new MSException("AGENT_VALIDATION_ERROR");return value;}
 private static String text(Map<String,Object>a,String k){if(!(a.get(k)instanceof String s)||s.isBlank())throw new MSException("AGENT_VALIDATION_ERROR");return s;}
 private static int number(Map<String,Object>a,String k,int d){if(a.get(k)==null)return d;if(!(a.get(k)instanceof Number n)||n.intValue()<1||n.intValue()>(k.equals("pageSize")?100:Integer.MAX_VALUE))throw new MSException("AGENT_VALIDATION_ERROR");return n.intValue();}
}
