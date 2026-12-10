package io.metersphere.agent.tool.functional;
import io.metersphere.agent.service.*;
import io.metersphere.agent.tool.*;
import java.util.*;
import org.springframework.context.annotation.*;
@Configuration
public class ExecutionFlowTools {
  @Bean public AgentMcpToolHandler flow_plan_save(ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){return handler("plan_save",plans,activity,advice,metrics);}
  @Bean public AgentMcpToolHandler flow_plan_get(ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){return handler("plan_get",plans,activity,advice,metrics);}
  @Bean public AgentMcpToolHandler flow_transition(ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){return handler("transition",plans,activity,advice,metrics);}
  @Bean public AgentMcpToolHandler flow_activity_append(ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){return handler("activity_append",plans,activity,advice,metrics);}
  @Bean public AgentMcpToolHandler flow_boundary(ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){return handler("boundary",plans,activity,advice,metrics);}
  @Bean public AgentMcpToolHandler flow_advice_list(ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){return handler("advice_list",plans,activity,advice,metrics);}
  @Bean public AgentMcpToolHandler flow_advice_respond(ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){return handler("advice_respond",plans,activity,advice,metrics);}
  @Bean public AgentMcpToolHandler flow_completion_review(ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){return handler("completion_review",plans,activity,advice,metrics);}
  @Bean public AgentMcpToolHandler flow_metrics_get(ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){return handler("metrics_get",plans,activity,advice,metrics);}
  private AgentMcpToolHandler handler(String action,ExecutionPlanService plans,ExecutionActivityService activity,ExecutionAdviceService advice,ExecutionFlowMetricsService metrics){
    boolean read=Set.of("plan_get","advice_list","completion_review","metrics_get").contains(action);
    return new AgentMcpToolHandler(){
      public String name(){return "metersphere.execution_flow."+action;}
      public String requiredScope(){return "USER_RBAC";}
      public String description(){return "Explicit host execution-flow protocol. Advice is non-blocking and only consumed at natural boundaries. Uses current user project roles; no additional Token scopes.";}
      public Map<String,Object> inputSchema(){
        var fields=new LinkedHashMap<String,Object>();fields.put("projectId",AgentMcpToolSchemas.string(1,64));fields.put("sessionId",AgentMcpToolSchemas.string(1,64));var required=new ArrayList<>(List.of("projectId","sessionId"));
        if(!read){fields.put("requestId",AgentMcpToolSchemas.requestId());required.add("requestId");}
        if(Set.of("plan_save","transition","advice_respond").contains(action)){fields.put("expectedRevision",Map.of("type","integer","minimum",0));required.add("expectedRevision");}
        switch(action){
          case "plan_save" -> {fields.put("seal",Map.of("type","boolean"));fields.put("capabilities",AgentMcpToolSchemas.objectAny());fields.put("items",Map.of("type","array","minItems",0,"maxItems",1000,"items",AgentMcpToolSchemas.objectAny()));required.add("items");}
          case "plan_get","advice_list" -> {fields.put("cursor",Map.of("type","integer","minimum",0));fields.put("size",Map.of("type","integer","minimum",1,"maximum",100));}
          case "transition" -> {for(String f:List.of("itemKey","from","to","resumeObservationRef","exclusionRef"))fields.put(f,AgentMcpToolSchemas.string(1,128));fields.put("resolvedOperations",Map.of("type","array","maxItems",100,"items",AgentMcpToolSchemas.objectAny()));fields.put("conditions",AgentMcpToolSchemas.objectAny());fields.put("suspension",AgentMcpToolSchemas.objectAny());fields.put("userRequested",Map.of("type","boolean"));fields.put("stepResults",Map.of("type","array","maxItems",100,"items",AgentMcpToolSchemas.objectAny()));required.addAll(List.of("itemKey","from","to"));}
          case "activity_append" -> {fields.put("events",Map.of("type","array","minItems",1,"maxItems",50,"items",AgentMcpToolSchemas.objectAny()));required.add("events");}
          case "boundary" -> {fields.put("boundaryId",AgentMcpToolSchemas.string(1,128));fields.put("kind",AgentMcpToolSchemas.enumString(List.of("CASE_END","BLOCKED","BEFORE_RESUME","BEFORE_FINISH")));fields.put("itemKey",AgentMcpToolSchemas.string(1,128));fields.put("progressRevision",Map.of("type","integer","minimum",0));required.addAll(List.of("boundaryId","kind","progressRevision"));}
          case "advice_respond" -> {fields.put("adviceId",AgentMcpToolSchemas.string(1,64));fields.put("outcome",AgentMcpToolSchemas.enumString(List.of("APPLIED","DEFERRED","DISMISSED")));fields.put("reasonCategory",AgentMcpToolSchemas.string(1,64));fields.put("reason",AgentMcpToolSchemas.string(1,500));required.addAll(List.of("adviceId","outcome","reasonCategory","reason"));}
        }
        if(action.equals("completion_review"))fields.put("requestId",AgentMcpToolSchemas.requestId());
        return AgentMcpToolSchemas.object(fields,required);
      }
      public Map<String,Object> annotations(){return AgentMcpToolSchemas.annotations(requiredScope(),read,false,true);}
      public Object execute(Map<String,Object> args){AgentMcpArgumentValidation.validate(inputSchema(),args);return ExecutionFlowDiagnostics.invoke(args,action,()->switch(action){
case "plan_save" -> plans.savePlan(args);
case "plan_get" -> plans.get(args);
case "transition" -> plans.transition(args);
case "activity_append" -> activity.append(args);
case "boundary" -> advice.boundary(args);
case "advice_list" -> advice.list(args);
case "advice_respond" -> advice.respond(args);
case "completion_review" -> plans.review(args);
case "metrics_get" -> metrics.get(args);
default -> throw new IllegalArgumentException("Unknown execution-flow action");});}
};}
}
