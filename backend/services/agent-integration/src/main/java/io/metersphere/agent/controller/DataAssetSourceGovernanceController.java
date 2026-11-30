package io.metersphere.agent.controller;
import java.util.Map;
import io.metersphere.agent.service.DataAssetSourceGovernanceService;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping({"/test-data-assets/legacy/system-items","/api/test-data-assets/legacy/system-items"})
public class DataAssetSourceGovernanceController {
 private final DataAssetSourceGovernanceService service;
 public DataAssetSourceGovernanceController(DataAssetSourceGovernanceService service){this.service=service;}
 @GetMapping public Map<String,Object> list(@RequestParam(required=false) String projectId,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize){return service.list(projectId,page,pageSize);}
 @PostMapping("/{id}/restore") public Map<String,Object> restore(@PathVariable String id,@RequestParam(required=false) String projectId,@RequestBody Map<String,Object> body){return service.restore(projectId,id,body);}
}
