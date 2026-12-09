package io.metersphere.agent.controller;

import io.metersphere.agent.service.AgentExecutionProgressService;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping(value={"/api/ai/execution-progress","/ai/execution-progress"},produces="application/json")
public class AgentExecutionProgressController {
    private final AgentExecutionProgressService service;
    public AgentExecutionProgressController(AgentExecutionProgressService service){this.service=service;}
    @GetMapping("/{sourceType}/{sourceId}") public Object get(@RequestParam String projectId,@PathVariable String sourceType,@PathVariable String sourceId){return service.get(Map.of("projectId",projectId,"sourceType",sourceType,"sourceId",sourceId));}
    @PutMapping public Object save(@RequestBody Map<String,Object> args){return service.save(args);}
    @GetMapping("/{sourceType}/{sourceId}/events") public Object events(@RequestParam String projectId,@PathVariable String sourceType,@PathVariable String sourceId,@RequestParam(defaultValue="0") int afterRevision){return service.events(Map.of("projectId",projectId,"sourceType",sourceType,"sourceId",sourceId,"afterRevision",afterRevision));}
    @PostMapping("/claim") public Object claim(@RequestBody Map<String,Object> args){return service.claim(args);}
    @PostMapping("/release") public Object release(@RequestBody Map<String,Object> args){return service.release(args);}
}
