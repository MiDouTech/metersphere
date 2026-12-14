package io.metersphere.agent.service;

import static io.metersphere.agent.service.ExecutionFlowSupport.*;
import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(rollbackFor=Exception.class,isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
public class ExecutionActivityService {
  final ExecutionPlanService plans;
  final ExecutionFlowRepository repository;
  public ExecutionActivityService(ExecutionPlanService plans,ExecutionFlowRepository repository){this.plans=plans;this.repository=repository;}
  public Map<String,Object> append(Map<String,Object> args){io.metersphere.agent.dto.ExecutionFlowRequest.validate("activity_append",args);validate(args);String actor=plans.authorize(args,true),project=text(args,"projectId",64),session=text(args,"sessionId",64);repository.lockRun(project,session,true);var replay=repository.replay(project,actor,"ACTIVITY",args);if(replay!=null)return replay;var plan=repository.plan(project,session,true);if(plan==null)throw error("FLOW_TRANSITION_INVALID","请先登记执行计划");
    var configured=repository.jdbc().queryForList("SELECT mode FROM agent_execution_flow_policy WHERE project_id=?",project);if(!configured.isEmpty()&&"OFF".equals(configured.getFirst().get("mode"))){Long through=repository.jdbc().queryForObject("SELECT MAX(sequence) FROM agent_execution_activity WHERE session_id=?",Long.class,session);return repository.receipt(project,actor,"ACTIVITY",args,Map.of("acceptedSequences",List.of(),"duplicateSequences",List.of(),"observationSkipped",true,"throughSequence",through==null?0:through));}
    var events=items(args.get("events"),50);if(events.isEmpty())throw error("FLOW_TRANSITION_INVALID","活动摘要不能为空");List<Long> accepted=new ArrayList<>(),duplicates=new ArrayList<>();var scopeKeys=new HashSet<>(repository.jdbc().queryForList("SELECT item_key FROM agent_execution_flow_item WHERE plan_id=?",String.class,plan.get("id")));
    for(var input:events){String clientId=text(input,"clientEventId",128);long seq=number(input,"sequence");if(seq<1)throw error("FLOW_TRANSITION_INVALID","活动序号无效");String eventHash=hash(input);var prior=repository.jdbc().queryForList("SELECT sequence,payload_hash FROM agent_execution_activity WHERE session_id=? AND client_event_id=?",session,clientId);if(!prior.isEmpty()){if(!eventHash.equals(prior.getFirst().get("payload_hash")))throw error("FLOW_VERSION_CONFLICT","相同活动编号内容不同");duplicates.add(seq);continue;}
      String kind=text(input,"kind",32),progress=text(input,"progressKind",32);if(!Set.of("READ_CONTEXT","OBSERVE","NAVIGATE","ACT","ASSERT","WAIT").contains(kind)||!Set.of("NONE","NEW_INFORMATION","BUSINESS_STATE","ASSERTION","DEPENDENCY").contains(progress))throw error("FLOW_TRANSITION_INVALID","活动类型无效");text(input,"operationFingerprint",128);text(input,"purpose",500);String item=text(input,"itemKey",128);if(!scopeKeys.contains(item))throw error("FLOW_TRANSITION_INVALID","活动不属于原始执行范围");for(String ref:strings(input.getOrDefault("resultRefs",List.of()),10))plans.requireObservation(session,ref);
      Long maximum=repository.jdbc().queryForObject("SELECT MAX(sequence) FROM agent_execution_activity WHERE session_id=?",Long.class,session);var event=new LinkedHashMap<>(input);event.put("receivedAt",System.currentTimeMillis());event.put("outOfOrder",maximum!=null&&seq<=maximum);repository.jdbc().update("INSERT INTO agent_execution_activity(id,session_id,client_event_id,sequence,received_at,payload_hash,payload_json,observation_level) VALUES(?,?,?,?,?,?,?,?)",UUID.randomUUID().toString(),session,clientId,seq,event.get("receivedAt"),eventHash,write(event),strings(input.getOrDefault("resultRefs",List.of()),10).isEmpty()?"HOST_DECLARED":"RECEIPT_LINKED");accepted.add(seq);
    }
    Long through=repository.jdbc().queryForObject("SELECT MAX(sequence) FROM agent_execution_activity WHERE session_id=?",Long.class,session);return repository.receipt(project,actor,"ACTIVITY",args,Map.of("acceptedSequences",accepted,"duplicateSequences",duplicates,"throughSequence",through==null?0:through));
  }
  List<Map<String,Object>> window(String session){var list=repository.jdbc().queryForList("SELECT payload_json FROM agent_execution_activity WHERE session_id=? ORDER BY sequence DESC LIMIT 200",session).stream().map(r->read((String)r.get("payload_json"))).filter(e->!Boolean.TRUE.equals(e.get("outOfOrder"))).toList();var ordered=new ArrayList<>(list);Collections.reverse(ordered);return ordered;}
}
