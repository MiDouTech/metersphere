package io.metersphere.agent.tool;
import io.metersphere.agent.service.TestAssetGovernanceMcpService;
import java.util.*;
import org.springframework.context.annotation.*;
@Configuration
public class TestAssetGovernanceMcpTools {
 @Bean public AgentMcpToolHandler testAssetGovernance(TestAssetGovernanceMcpService service){
  var fields=new LinkedHashMap<String,Object>();fields.put("sourceProjectId",AgentMcpToolSchemas.string(1,64));fields.put("action",AgentMcpToolSchemas.enumString(List.of("import_guidance","categories","global_catalog","global_versions","metadata","publish_version","deprecate_version","category_create","category_update","category_delete","category_reorder","assign","batch_assign","source_governance")));
  for(String key:List.of("id","assetType","categoryId","versionId","projectId"))fields.put(key,AgentMcpToolSchemas.string(1,64));
  fields.put("keyword",AgentMcpToolSchemas.string(0,255));fields.put("status",AgentMcpToolSchemas.string(0,64));fields.put("requestId",AgentMcpToolSchemas.string(1,128));fields.put("confirm",Map.of("type","boolean"));fields.put("includeDescendants",Map.of("type","boolean"));fields.put("page",Map.of("type","integer","minimum",1));fields.put("pageSize",Map.of("type","integer","minimum",1,"maximum",100));fields.put("updatedAfter",Map.of("type","integer","minimum",0));fields.put("creationSources",Map.of("type","array","maxItems",6,"items",AgentMcpToolSchemas.string(1,64)));fields.put("data",Map.of("type","object"));
  var schema=AgentMcpToolSchemas.object(fields,List.of("sourceProjectId","action"));
  return new AgentMcpToolHandler(){public String name(){return "metersphere.test_asset.governance";}public String requiredScope(){return "USER_RBAC";}public String description(){return "Manage existing browser asset categories, provenance and global version/catalog queries. Writes require confirm and stable requestId; current roles and organization are checked on every replay. No new Token scopes.";}public Map<String,Object>inputSchema(){return schema;}public Map<String,Object>annotations(){return Map.of("readOnlyHint",false,"destructiveHint",true,"authorization","USER_RBAC");}public Object execute(Map<String,Object>a){AgentMcpArgumentValidation.validate(schema,a);return service.execute(a);}};
 }
}
