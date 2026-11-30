package io.metersphere.agent.tool;
import io.metersphere.agent.service.BusinessAssetManagementMcpService;
import java.util.*;
import org.springframework.context.annotation.*;
@Configuration
public class BusinessAssetManagementMcpTools {
 @Bean public AgentMcpToolHandler businessAssetManagement(BusinessAssetManagementMcpService service) {
  var fields=new LinkedHashMap<String,Object>();
  fields.put("sourceProjectId",AgentMcpToolSchemas.string(1,64));
  fields.put("action",AgentMcpToolSchemas.enumString(List.of("list","evidence","legacy_inventory","versions","legacy_import","merge","select_version","archive")));
  for(String key:List.of("id","versionId"))fields.put(key,AgentMcpToolSchemas.string(1,64));
  fields.put("requestId",AgentMcpToolSchemas.string(1,128));fields.put("reason",AgentMcpToolSchemas.string(1,500));fields.put("keyword",AgentMcpToolSchemas.string(0,255));
  fields.put("revision",Map.of("type","integer","minimum",0,"maximum",Integer.MAX_VALUE));fields.put("archived",Map.of("type","boolean"));fields.put("confirm",Map.of("type","boolean"));fields.put("data",Map.of("type","object"));
  var schema=AgentMcpToolSchemas.object(fields,List.of("sourceProjectId","action"));
  return new AgentMcpToolHandler(){
   public String name(){return "metersphere.business_asset.manage";}
   public String requiredScope(){return "USER_RBAC";}
   public String description(){return "Browser-equivalent business asset management. Writes require confirm, revision and stable requestId; current roles, organization and source access are rechecked on replay. No extra Token scope.";}
   public Map<String,Object> inputSchema(){return schema;}
   public Map<String,Object> annotations(){return Map.of("readOnlyHint",false,"destructiveHint",true,"authorization","USER_RBAC");}
   public Object execute(Map<String,Object> args){AgentMcpArgumentValidation.validate(schema,args);return service.execute(args);}
  };
 }
}
