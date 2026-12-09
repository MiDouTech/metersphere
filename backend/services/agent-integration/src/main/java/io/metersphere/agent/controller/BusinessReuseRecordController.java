package io.metersphere.agent.controller;

import io.metersphere.agent.service.BusinessReuseRecordService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/reuse-records","/api/reuse-records"})
public class BusinessReuseRecordController {
  private final BusinessReuseRecordService service;
  public BusinessReuseRecordController(BusinessReuseRecordService service) {this.service=service;}
  @PostMapping public Map<String,Object> save(@RequestBody Map<String,Object> request) {return service.save(request);}
  @GetMapping("/{id}") public Map<String,Object> detail(@RequestParam String sourceProjectId,@PathVariable String id) {return service.detail(sourceProjectId,id);}
  @GetMapping public Map<String,Object> list(@RequestParam String sourceProjectId,@RequestParam(required=false) String assetId,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) String cursor,@RequestParam(required=false) String sourceType,@RequestParam(required=false) String sourceId,@RequestParam(required=false) String status,@RequestParam(required=false) String knowledgeUsage,@RequestParam(required=false) String keyword) {return service.list(sourceProjectId,assetId,page,size,cursor,sourceType,sourceId,status,knowledgeUsage,keyword);}
  @GetMapping("/{id}/evidence/{evidenceId}") public Map<String,Object> evidence(@RequestParam String sourceProjectId,@PathVariable String id,@PathVariable String evidenceId) {return service.evidence(sourceProjectId,id,evidenceId);}
  @GetMapping("/requests/{requestId}") public Map<String,Object> requestStatus(@RequestParam String sourceProjectId,@PathVariable String requestId) {return service.requestStatus(sourceProjectId,requestId);}
}
