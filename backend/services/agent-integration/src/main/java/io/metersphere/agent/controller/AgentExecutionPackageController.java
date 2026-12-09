package io.metersphere.agent.controller;

import io.metersphere.agent.service.AgentExecutionPackageService;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Application service performs fresh source/project authorization for Web and MCP. */
@RestController
@RequestMapping(value={"/api/ai/execution-packages","/ai/execution-packages"},produces="application/json")
public class AgentExecutionPackageController {
    private final AgentExecutionPackageService service;
    public AgentExecutionPackageController(AgentExecutionPackageService service){this.service=service;}
    @GetMapping public Object search(@RequestParam String projectId,@RequestParam(defaultValue="0") int offset){return service.search(Map.of("projectId",projectId,"offset",offset));}
    @GetMapping("/versions/{versionId}") public Object get(@RequestParam String projectId,@PathVariable String versionId){return service.getVersion(Map.of("projectId",projectId,"versionId",versionId));}
    @PostMapping("/candidates") public Object save(@RequestBody Map<String,Object> request){return service.saveCandidate(request);}
    @PostMapping("/publish") public Object publish(@RequestBody Map<String,Object> request){return service.publish(request);}
    @PostMapping("/status") public Object status(@RequestBody Map<String,Object> request){return service.changeStatus(request);}
    @PostMapping("/rollback") public Object rollback(@RequestBody Map<String,Object> request){return service.rollback(request);}
    @GetMapping("/{packageId}/versions") public Object versions(@RequestParam String projectId,@PathVariable String packageId,@RequestParam(defaultValue="0") int offset){return service.listVersions(Map.of("projectId",projectId,"packageId",packageId,"offset",offset));}
    @PostMapping("/uploads") public Object prepareUpload(@RequestBody Map<String,Object> request){return service.prepareUpload(request);}
    @PostMapping("/uploads/chunks") public Object uploadChunk(@RequestBody Map<String,Object> request){return service.uploadChunk(request);}
    @PostMapping("/uploads/complete") public Object completeUpload(@RequestBody Map<String,Object> request){return service.completeUpload(request);}
    @PostMapping("/uploads/cancel") public Object cancelUpload(@RequestBody Map<String,Object> request){return service.cancelUpload(request);}
    @GetMapping("/uploads/{uploadId}") public Object uploadStatus(@RequestParam String projectId,@PathVariable String uploadId){return service.getUpload(Map.of("projectId",projectId,"uploadId",uploadId));}
    @GetMapping("/versions/{versionId}/content") public Object download(@RequestParam String projectId,@PathVariable String versionId,@RequestParam(defaultValue="0") int offset){return service.download(Map.of("projectId",projectId,"versionId",versionId,"offset",offset));}
    @GetMapping("/requests/{requestId}") public Object receipt(@RequestParam String projectId,@RequestParam String operation,@PathVariable String requestId){return service.getReceipt(Map.of("projectId",projectId,"operation",operation,"requestId",requestId));}
}
