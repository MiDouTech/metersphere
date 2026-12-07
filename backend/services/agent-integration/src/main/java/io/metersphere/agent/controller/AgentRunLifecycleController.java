package io.metersphere.agent.controller;

import io.metersphere.agent.service.AgentRunLifecycleService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/execution-runs", "/api/execution-runs"})
public class AgentRunLifecycleController {
  private final AgentRunLifecycleService service;

  public AgentRunLifecycleController(AgentRunLifecycleService service) {
    this.service = service;
  }

  @PostMapping
  public Map<String, Object> manage(@RequestBody Map<String, Object> args) {
    return service.manage(args);
  }

  @GetMapping
  public Map<String, Object> list(
      @RequestParam String projectId,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(required = false) String cursor,
      @RequestParam(required = false) String sourceType,
      @RequestParam(required = false) String keyword,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Long createdAfter,
      @RequestParam(required = false) Long createdBefore) {
    var args = new java.util.LinkedHashMap<String, Object>();
    args.put("size", size);
    args.put("cursor", cursor);
    args.put("sourceType", sourceType);
    args.put("keyword", keyword);
    args.put("status", status);
    if (createdAfter != null) args.put("createdAfter", createdAfter);
    if (createdBefore != null) args.put("createdBefore", createdBefore);
    return service.list(projectId, args);
  }

  @GetMapping("/{id}")
  public Map<String, Object> get(@RequestParam String projectId, @PathVariable String id) {
    return service.get(projectId, id);
  }

  @GetMapping("/{id}/operations/{requestId}")
  public Map<String, Object> receipt(
      @RequestParam String projectId, @PathVariable String id, @PathVariable String requestId) {
    return service.operationReceipt(projectId, id, requestId);
  }

  @GetMapping("/source/{type}/{id}")
  public Map<String, Object> source(
      @RequestParam String projectId, @PathVariable String type, @PathVariable String id) {
    return service.manage(
        Map.of("action", "SOURCE", "projectId", projectId, "sourceType", type, "sourceId", id));
  }
}
