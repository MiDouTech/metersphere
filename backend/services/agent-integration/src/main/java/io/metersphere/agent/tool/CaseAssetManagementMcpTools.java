package io.metersphere.agent.tool;
import io.metersphere.agent.service.*;
import java.util.*;
import org.springframework.context.annotation.*;
@Configuration
public class CaseAssetManagementMcpTools {
 @Bean public AgentMcpToolHandler caseAssetManage(CaseAssetManagementMcpService service) {
  var fields=new LinkedHashMap<String,Object>();
  fields.put("sourceProjectId",AgentMcpToolSchemas.string(1,64));
  var actions=new ArrayList<>(CaseAssetManagementMcpService.READS);actions.addAll(CaseAssetManagementMcpService.WRITES);Collections.sort(actions);
  fields.put("action",AgentMcpToolSchemas.enumString(actions));
  for(String key:List.of("id","catalogId","systemId","fileId"))fields.put(key,AgentMcpToolSchemas.string(1,64));
  fields.put("type",AgentMcpToolSchemas.enumString(List.of("Excel","Xmind")));
  fields.put("data",Map.of("type","object"));fields.put("confirm",Map.of("type","boolean"));fields.put("pinned",Map.of("type","boolean"));fields.put("local",Map.of("type","boolean"));
  fields.put("requestId",AgentMcpToolSchemas.string(1,128));fields.put("fileName",AgentMcpToolSchemas.string(1,255));fields.put("base64",AgentMcpToolSchemas.string(0,41943040));
  fields.put("page",Map.of("type","integer","minimum",1));fields.put("pageSize",Map.of("type","integer","minimum",1,"maximum",100));fields.put("offset",Map.of("type","integer","minimum",0));fields.put("chunkSize",Map.of("type","integer","minimum",1,"maximum",65536));
  var schema=AgentMcpToolSchemas.object(fields,List.of("sourceProjectId","action"));
  return new AgentMcpToolHandler(){
   public String name(){return "metersphere.case_asset.manage";}public String requiredScope(){return "USER_RBAC";}
   public String description(){return "Organization case asset directories, systems/modules, cases and historical case IDs, attachments, durable batch/import/export tasks. Before authoring, call read-only reuse_search with data.platform (exact business system), optional data.module (unique name) or data.modulePath (names from root), optional data.keyword and top-level page/pageSize (5-100). Use systems to disambiguate. Check candidate catalogId and id via case_detail for setup, steps and expected results before reuse. sourceProjectId selects Token-whitelisted organization context. Uses current linked user roles. Writes require confirm=true and stable requestId; data uses the corresponding web request DTO. Template action returns complete base64 up to 64KiB; use the page for larger templates. Other downloads are base64 chunks up to 65536 bytes. Imports/uploads accept bounded base64 files. No new Token scopes.";}
   public Map<String,Object> inputSchema(){return schema;}public Map<String,Object> annotations(){return Map.of("authorization","USER_RBAC","readOnlyHint",false,"destructiveHint",true,"idempotentHint",true,"openWorldHint",false);}
   public Object execute(Map<String,Object> args){return DataAssetErrors.nativeBoundary(()->{try{var mapper=new com.fasterxml.jackson.databind.ObjectMapper();if(!com.github.fge.jsonschema.main.JsonSchemaFactory.byDefault().getJsonSchema(mapper.valueToTree(schema)).validateUnchecked(mapper.valueToTree(args)).isSuccess())throw new IllegalArgumentException();}catch(Exception e){throw new io.metersphere.sdk.exception.MSException("AGENT_VALIDATION_ERROR");}return service.execute(args);});}
  };
 }
}
