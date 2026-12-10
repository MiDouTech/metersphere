package io.metersphere.agent.service;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import static io.metersphere.agent.service.ExecutionFlowSupport.*;

/** One canonical action set per source; independent scenario slots retain their own recovery state. */
final class ExecutionCompositionProgressGuard {
  private static final String PROTOCOL="execution-composition.v1";
  private static final Set<String> CORE=Set.of("operationKey","nodeKey","compositionKey","status","sideEffect","dispatched","resolution","reconciliationRef");
  private static final Set<String> NODE_FIELDS=Set.of("status","operationKey","versionId","bundleHash","compositionHash","sideEffect","dispatched","outputRef","outputHash","checkpointKey","assertionResults","reconciliationRef","resolution","failureStage","errorCategory","failedAt","rootType");
  private ExecutionCompositionProgressGuard(){}
  static Map<String,Object> composition(Map<String,Object> state){
    if(state.get("executionComposition") instanceof Map<?,?> nested&&PROTOCOL.equals(nested.get("schemaVersion")))return object(nested);
    return PROTOCOL.equals(state.get("schemaVersion"))?state:null;
  }
  private static BusinessGovernanceException invalid(){return new BusinessGovernanceException("EXECUTION_COMPOSITION_INVALID","组合检查点的场景、节点与动作记录不一致或身份重复");}
  private static BusinessGovernanceException required(){return new BusinessGovernanceException("EXECUTION_PROGRESS_RECONCILIATION_REQUIRED","仍有未核对业务操作，不能覆盖或移除；请按原动作身份提供真实核对依据");}
  private static String identity(Map<String,Object> action){return action.get("operationKey") instanceof String key&&!key.isBlank()?key:"metadata:"+hash(action);}
  private static LinkedHashMap<String,Map<String,Object>> unique(List<Map<String,Object>> actions){var result=new LinkedHashMap<String,Map<String,Object>>();for(var action:actions){String key=identity(action);if(result.putIfAbsent(key,new LinkedHashMap<>(action))!=null&&action.containsKey("operationKey"))throw invalid();if(Boolean.TRUE.equals(action.get("sideEffect")))text(action,"operationKey",128);}return result;}
  private static LinkedHashMap<String,Map<String,Object>> scopes(Map<String,Object> state){var result=new LinkedHashMap<String,Map<String,Object>>();if(state.get("executionCompositions") instanceof Map<?,?> groups)for(var entry:groups.entrySet())result.put(String.valueOf(entry.getKey()),object(entry.getValue()));var active=composition(state);if(active!=null)result.put(text(active,"compositionKey",128),active);return result;}
  private static Map<String,Object> action(String key,String nodeKey,Map<String,Object> node){var result=new LinkedHashMap<String,Object>();for(String field:List.of("operationKey","status","sideEffect","dispatched","resolution","reconciliationRef"))if(node.containsKey(field))result.put(field,node.get(field));result.put("compositionKey",key);result.put("nodeKey",nodeKey);return result;}
  private static void sameCore(Map<String,Object> claimed,Map<String,Object> canonical){for(String field:CORE)if(!Objects.equals(claimed.get(field),canonical.get(field)))throw invalid();}
  private static Map<String,Object> normalize(Map<String,Object> scope){
    String key=text(scope,"compositionKey",128),fingerprint=text(scope,"compositionHash",64);if(!PROTOCOL.equals(scope.get("schemaVersion"))||!fingerprint.matches("[a-f0-9]{64}"))throw invalid();var nodes=object(scope.get("nodes"));if(nodes.size()>100)throw invalid();var derived=new LinkedHashMap<String,Map<String,Object>>();
    for(var entry:nodes.entrySet()){
      String nodeKey=entry.getKey();if(nodeKey.isBlank()||nodeKey.length()>128)throw invalid();var node=object(entry.getValue());if(!NODE_FIELDS.containsAll(node.keySet())||!(node.get("sideEffect") instanceof Boolean)||!Set.of("PREPARED","UNKNOWN","CONFIRMED","BLOCKED","FAILED").contains(text(node,"status",24))||!fingerprint.equals(node.get("compositionHash")))throw invalid();for(String field:List.of("failureStage","errorCategory"))if(node.containsKey(field)&&!text(node,field,64).matches("[A-Z][A-Z0-9_]{0,63}"))throw invalid();if(node.containsKey("failedAt"))number(node,"failedAt");if(node.containsKey("rootType")&&!Set.of("Error","TypeError","RangeError","AbortError","TimeoutError","OTHER").contains(text(node,"rootType",32)))throw invalid();text(node,"versionId",64);if(!text(node,"bundleHash",64).matches("[a-f0-9]{64}"))throw invalid();String operation=text(node,"operationKey",128);if(derived.putIfAbsent(operation,action(key,nodeKey,node))!=null)throw invalid();if(node.containsKey("dispatched")&&!(node.get("dispatched") instanceof Boolean))throw invalid();
      if("CONFIRMED".equals(node.get("status"))){if(!text(node,"outputRef",128).matches("[A-Za-z0-9_.:-]+")||!text(node,"outputHash",64).matches("[a-f0-9]{64}")||object(node.get("assertionResults")).values().stream().anyMatch(value->!(value instanceof Boolean)))throw invalid();}
    }
    if(scope.containsKey("actions")){var claims=unique(items(scope.get("actions"),100));if(!claims.keySet().equals(derived.keySet()))throw invalid();for(var entry:claims.entrySet())sameCore(entry.getValue(),derived.get(entry.getKey()));}
    var normalized=new LinkedHashMap<String,Object>();normalized.put("schemaVersion",PROTOCOL);normalized.put("compositionKey",key);normalized.put("compositionHash",fingerprint);normalized.put("nodes",nodes);normalized.put("actions",List.copyOf(derived.values()));return normalized;
  }
  private static LinkedHashMap<String,Map<String,Object>> derived(Map<String,Object> scope){return unique(items(scope.get("actions"),100));}
  private static boolean pending(Map<String,Object> action){return Boolean.TRUE.equals(action.get("sideEffect"))&&!"CONFIRMED".equals(action.get("status"));}
  private static void scopeAccess(JdbcTemplate jdbc,String type,String source,Map<String,Object> active){
    String key=text(active,"compositionKey",128);
    if("EXTERNAL_SESSION".equals(type)){var rows=jdbc.queryForList("SELECT scope_json FROM agent_run_lifecycle WHERE session_id=? FOR UPDATE",source);if(rows.size()!=1)throw invalid();try{if(!new com.fasterxml.jackson.databind.ObjectMapper().readValue(String.valueOf(rows.getFirst().get("scope_json")),List.class).contains(key))throw invalid();}catch(java.io.IOException error){throw invalid();}}
    else if("TASK".equals(type)){
      if(jdbc.queryForList("SELECT id FROM ai_execution_case WHERE task_id=? AND id=? FOR UPDATE",source,key).isEmpty())throw invalid();
      for(var node:object(active.get("nodes")).values()){var data=object(node);if(Boolean.TRUE.equals(data.get("sideEffect"))&&jdbc.queryForList("SELECT id FROM ai_execution_step WHERE task_id=? AND execution_case_id=? AND id=? FOR UPDATE",source,key,data.get("operationKey")).isEmpty())throw new BusinessGovernanceException("EXECUTION_COMPOSITION_STEP_REQUIRED","个人任务的业务写节点必须绑定本用例原生执行步骤身份");}
    }else throw invalid();
  }
  static Map<String,Object> merge(JdbcTemplate jdbc,Map<String,Object> incoming,Map<String,Object> prior,String type,String source,long revision){
    var old=prior==null?new LinkedHashMap<String,Object>():read((String)prior.get("state_json"));var before=composition(old);var requested=composition(incoming);var groups=scopes(old);
    if(incoming.containsKey("executionCompositions")&&(before==null&&groups.isEmpty()||!hash(incoming.get("executionCompositions")).equals(hash(old.getOrDefault("executionCompositions",Map.of())))))throw invalid();
    if(before==null&&requested==null&&groups.isEmpty())return incoming;
    var previous=unique(items(old.getOrDefault("actions",List.of()),10000));var supplied=incoming.containsKey("actions")?unique(items(incoming.get("actions"),10000)):null;
    var active=normalize(requested!=null?requested:before);String key=text(active,"compositionKey",128);scopeAccess(jdbc,type,source,active);
    var oldScope=groups.get(key);if(oldScope!=null){oldScope=normalize(oldScope);var oldOwned=derived(oldScope);var nextOwned=derived(active);for(var entry:oldOwned.entrySet())if(pending(entry.getValue())&&(!Objects.equals(oldScope.get("compositionHash"),active.get("compositionHash"))||!nextOwned.containsKey(entry.getKey())||!Objects.equals(entry.getValue().get("nodeKey"),nextOwned.get(entry.getKey()).get("nodeKey"))))throw required();}
    groups.put(key,active);if(groups.size()>1000)throw invalid();var canonical=new LinkedHashMap<String,Map<String,Object>>();var normalizedGroups=new LinkedHashMap<String,Object>();
    for(var entry:groups.entrySet()){var normalized=normalize(entry.getValue());if(!entry.getKey().equals(normalized.get("compositionKey")))throw invalid();normalizedGroups.put(entry.getKey(),normalized);for(var record:derived(normalized).entrySet())if(canonical.putIfAbsent(record.getKey(),record.getValue())!=null)throw invalid();}
    if(supplied!=null)for(var entry:canonical.entrySet()){var claim=supplied.get(entry.getKey());if(claim!=null)sameCore(claim,entry.getValue());}
    var candidate=new LinkedHashMap<String,Map<String,Object>>();for(var entry:previous.entrySet())candidate.put(entry.getKey(),new LinkedHashMap<>(entry.getValue()));
    if(supplied!=null)for(var entry:supplied.entrySet())if(!canonical.containsKey(entry.getKey()))candidate.put(entry.getKey(),entry.getValue());candidate.putAll(canonical);
    // An explicit actions-only deletion is invalid; a full namespace may omit its root mirror safely.
    if(supplied!=null&&requested==null)for(var entry:previous.entrySet())if(pending(entry.getValue())&&!supplied.containsKey(entry.getKey()))throw required();
    for(var entry:previous.entrySet()){
      var action=entry.getValue();var next=candidate.get(entry.getKey());if(next==null)throw required();
      if(pending(action)){
        String status=Objects.toString(action.get("status"),"");boolean same=Boolean.TRUE.equals(next.get("sideEffect"))&&Objects.equals(action.get("status"),next.get("status"));boolean response="PREPARED".equals(status)&&"CONFIRMED".equals(next.get("status"))&&Boolean.TRUE.equals(next.get("dispatched"));boolean notDispatched="PREPARED".equals(status)&&"FAILED".equals(next.get("status"))&&Boolean.FALSE.equals(next.get("sideEffect"))&&Boolean.FALSE.equals(next.get("dispatched"));boolean unknown="PREPARED".equals(status)&&"UNKNOWN".equals(next.get("status"))&&Boolean.TRUE.equals(next.get("sideEffect"));if(!same&&!response&&!notDispatched&&!unknown)verifyResolution(jdbc,type,source,text(action,"operationKey",128),action,next,prior);
      }else if(Boolean.TRUE.equals(action.get("sideEffect"))&&"CONFIRMED".equals(action.get("status"))&&!"CONFIRMED".equals(next.get("status")))throw required();
    }
    long now=System.currentTimeMillis();for(var entry:candidate.entrySet())if(pending(entry.getValue())){var action=entry.getValue();var preceding=previous.get(entry.getKey());boolean same=preceding!=null&&Objects.equals(preceding.get("status"),action.get("status"));action.put("pendingSince",same?preceding.getOrDefault("pendingSince",prior==null?now:prior.get("update_time")):now);action.put("pendingEpoch",same?preceding.getOrDefault("pendingEpoch",prior==null?revision+1:prior.get("revision")):revision+1);}
    if(candidate.size()>10000)throw invalid();var result=new LinkedHashMap<String,Object>(old);result.putAll(incoming);result.put("executionComposition",active);result.put("executionCompositions",normalizedGroups);result.put("actions",List.copyOf(candidate.values()));
    if(PROTOCOL.equals(result.get("schemaVersion"))){result.put("compositionKey",key);result.put("compositionHash",active.get("compositionHash"));result.put("nodes",active.get("nodes"));}return result;
  }
  private static void verifyResolution(JdbcTemplate jdbc,String type,String source,String operation,Map<String,Object> old,Map<String,Object> next,Map<String,Object> row){
    String resolution=Objects.toString(next.get("resolution"),"");if(!Set.of("CONFIRMED_EXECUTED","CONFIRMED_NOT_EXECUTED").contains(resolution))throw required();if("CONFIRMED_EXECUTED".equals(resolution)&&(!"CONFIRMED".equals(next.get("status"))||!Boolean.TRUE.equals(next.get("sideEffect"))))throw required();if("CONFIRMED_NOT_EXECUTED".equals(resolution)&&!Boolean.FALSE.equals(next.get("sideEffect")))throw required();String ref=text(next,"reconciliationRef",64);long since=((Number)old.getOrDefault("pendingSince",row.get("update_time"))).longValue();
    if("EXTERNAL_SESSION".equals(type)){String node=Objects.toString(old.get("nodeKey"),operation),epoch=String.valueOf(old.getOrDefault("pendingEpoch",row.get("revision")));String request=ExecutionPlanService.observationRequestKey(source,node,operation+"@progress:"+epoch,"RECONCILE");if(jdbc.queryForList("SELECT id FROM external_executor_event WHERE session_id=? AND id=? AND request_key=? AND event_type='OBSERVATION' AND outcome='PASSED' AND create_time>=? FOR UPDATE",source,ref,request,since).isEmpty())throw required();}
    else if("TASK".equals(type)){if(jdbc.queryForList("SELECT id FROM ai_execution_artifact WHERE task_id=? AND step_id=? AND id=? AND status='AVAILABLE' AND create_time>? FOR UPDATE",source,operation,ref,since).isEmpty())throw required();}
    else throw required();
  }
}
