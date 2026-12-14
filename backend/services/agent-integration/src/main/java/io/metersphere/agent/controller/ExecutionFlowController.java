package io.metersphere.agent.controller;

import io.metersphere.agent.service.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value={"/api/ai/execution-flow","/ai/execution-flow"},produces="application/json")
public class ExecutionFlowController {
  private final ExecutionPlanService plans;private final ExecutionActivityService activities;private final ExecutionAdviceService advice;private final ExecutionFlowMetricsService metrics;
  public ExecutionFlowController(ExecutionPlanService p,ExecutionActivityService a,ExecutionAdviceService d,ExecutionFlowMetricsService m){plans=p;activities=a;advice=d;metrics=m;}
  private Map<String,Object> identity(String project,String session){return Map.of("projectId",project,"sessionId",session);}
  private Map<String,Object> path(Map<String,Object> body,String session){var result=new LinkedHashMap<>(body);result.put("sessionId",session);return result;}
  @PostMapping("/plans") public Object save(@RequestBody Map<String,Object> body){return ExecutionFlowDiagnostics.invoke(body,"PLAN_SAVE",()->plans.savePlan(body));}
  @GetMapping("/{session}/plan") public Object plan(@PathVariable String session,@RequestParam String projectId,@RequestParam(defaultValue="0") int cursor,@RequestParam(defaultValue="100") int size){var q=new LinkedHashMap<>(identity(projectId,session));q.put("cursor",cursor);q.put("size",size);return plans.get(q);}
  @PostMapping("/{session}/transitions") public Object transition(@PathVariable String session,@RequestBody Map<String,Object> body){var q=path(body,session);return ExecutionFlowDiagnostics.invoke(q,"TRANSITION",()->plans.transition(q));}
  @PostMapping("/{session}/activity") public Object activity(@PathVariable String session,@RequestBody Map<String,Object> body){var q=path(body,session);return ExecutionFlowDiagnostics.invoke(q,"ACTIVITY",()->activities.append(q));}
  @PostMapping("/{session}/boundaries") public Object boundary(@PathVariable String session,@RequestBody Map<String,Object> body){var q=path(body,session);return ExecutionFlowDiagnostics.invoke(q,"BOUNDARY",()->advice.boundary(q));}
  @GetMapping("/{session}/advice") public Object advice(@PathVariable String session,@RequestParam String projectId,@RequestParam(defaultValue="0") int cursor,@RequestParam(defaultValue="100") int size){var q=new LinkedHashMap<>(identity(projectId,session));q.put("cursor",cursor);q.put("size",size);return advice.list(q);}
  @PostMapping("/{session}/advice/{id}/response") public Object response(@PathVariable String session,@PathVariable String id,@RequestBody Map<String,Object> body){var q=path(body,session);q.put("adviceId",id);return ExecutionFlowDiagnostics.invoke(q,"ADVICE_RESPONSE",()->advice.respond(q));}
  @PostMapping("/{session}/completion-review") public Object review(@PathVariable String session,@RequestBody Map<String,Object> body){return plans.review(path(body,session));}
  @GetMapping("/{session}/metrics") public Object metrics(@PathVariable String session,@RequestParam String projectId){return metrics.get(identity(projectId,session));}
  @GetMapping("/policy") public Object policy(@RequestParam String projectId){return advice.policy(Map.of("projectId",projectId));}
  @PutMapping("/policy") public Object policy(@RequestBody Map<String,Object> body){return ExecutionFlowDiagnostics.invoke(body,"POLICY_SAVE",()->advice.savePolicy(body));}
}
