package io.metersphere.agent.controller;

import io.metersphere.agent.service.AgentDirectExecutionService;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Native Agent Token endpoints; existing authorization and evidence gate remain authoritative. */
@RestController
@RequestMapping(value={"/api/ai/functional-executions/v2","/ai/functional-executions/v2"},produces="application/json")
public class AgentIntentExecutionController {
    private final AgentDirectExecutionService service;
    public AgentIntentExecutionController(AgentDirectExecutionService service){this.service=service;}
    @GetMapping("/contract") public Object contract(@RequestParam String projectId,@RequestParam String caseId){return service.contractV2(Map.of("projectId",projectId,"caseId",caseId));}
    @PostMapping public Object submit(@RequestBody Map<String,Object> input){return service.submitV2(input);}
}
