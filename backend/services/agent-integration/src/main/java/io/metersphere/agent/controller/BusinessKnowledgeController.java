package io.metersphere.agent.controller;

import io.metersphere.agent.service.BusinessKnowledgeService;
import io.metersphere.agent.service.KnowledgeMigrationService;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/business-assets/knowledge","/api/business-assets/knowledge"})
public class BusinessKnowledgeController {
  private final BusinessKnowledgeService knowledge;
  private final KnowledgeMigrationService migration;
  public BusinessKnowledgeController(BusinessKnowledgeService knowledge,KnowledgeMigrationService migration){this.knowledge=knowledge;this.migration=migration;}
  @PostMapping("/validate") public Map<String,Object> validate(@RequestBody Map<String,Object> request){return knowledge.validate(request);}
  @PostMapping("/drafts") public Map<String,Object> draft(@RequestBody Map<String,Object> request){return knowledge.draft(request);}
  @GetMapping("/drafts") public List<Map<String,Object>> drafts(@RequestParam(required=false) String sourceProjectId,@RequestParam(required=false) String assetId){return knowledge.drafts(sourceProjectId,assetId);}
  @GetMapping("/drafts/{id}") public Map<String,Object> draft(@RequestParam(required=false) String sourceProjectId,@PathVariable String id){return knowledge.readDraft(sourceProjectId,id);}
  @PostMapping("/publish") public Map<String,Object> publish(@RequestBody Map<String,Object> request){return knowledge.publish(request);}
  @GetMapping("/requests/{requestId}") public Map<String,Object> status(@RequestParam(required=false) String sourceProjectId,@RequestParam String operation,@PathVariable String requestId){return knowledge.requestStatus(sourceProjectId,operation,requestId);}
  @GetMapping("/assets/{assetId}") public Map<String,Object> get(@RequestParam(required=false) String sourceProjectId,@PathVariable String assetId,@RequestParam(required=false) String versionId){return knowledge.knowledge(sourceProjectId,assetId,versionId);}
  @GetMapping("/assets/{assetId}/history") public List<Map<String,Object>> history(@RequestParam(required=false) String sourceProjectId,@PathVariable String assetId){return knowledge.history(sourceProjectId,assetId);}
  @PostMapping("/migrations/preview") public Map<String,Object> preview(@RequestBody Map<String,Object> request){return migration.preview(request);}
  @PostMapping("/migrations/commit") public Map<String,Object> commit(@RequestBody Map<String,Object> request){return migration.commit(request);}
  @GetMapping("/migrations/{id}") public Map<String,Object> job(@RequestParam String sourceProjectId,@PathVariable String id){return migration.job(sourceProjectId,id);}
  @PostMapping("/migrations/{id}/control") public Map<String,Object> control(@PathVariable String id,@RequestBody Map<String,Object> request){return migration.control(request,id);}
}
