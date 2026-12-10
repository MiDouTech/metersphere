package io.metersphere.agent.dto;

import io.metersphere.agent.service.BusinessGovernanceException;
import java.util.*;

/** Shared Web/MCP field contract. Services enforce permissions and semantic transitions. */
public final class ExecutionFlowRequest {
  private ExecutionFlowRequest(){}
  public static void validate(String action,Map<String,Object> args){
    var allowed=new HashSet<>(List.of("projectId","sessionId","requestId","expectedRevision"));
    allowed.addAll(switch(action){
      case "plan_save" -> Set.of("seal","capabilities","items");
      case "plan_get","advice_list" -> Set.of("cursor","size");
      case "transition" -> Set.of("itemKey","from","to","stepResults","suspension","conditions","exclusionRef","userRequested","resumeObservationRef","resolvedOperations");
      case "activity_append" -> Set.of("events");
      case "boundary" -> Set.of("boundaryId","kind","itemKey","progressRevision");
      case "advice_respond" -> Set.of("adviceId","outcome","reasonCategory","reason");
      case "policy" -> Set.of("mode");
      default -> Set.of();
    });
    if(!allowed.containsAll(args.keySet()))throw new BusinessGovernanceException("FLOW_TRANSITION_INVALID","执行请求包含未知字段");
    if(args.get("requestId") instanceof String id&&!id.matches("[A-Za-z0-9_.:-]{1,128}"))throw new BusinessGovernanceException("FLOW_TRANSITION_INVALID","执行请求编号格式无效");
  }
}
