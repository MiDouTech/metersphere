package io.metersphere.agent.controller;
import io.metersphere.agent.service.CaseAssetTemplateService;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping({"/case-asset/catalog","/api/case-asset/catalog"})
public class CaseAssetTemplateController {
 private final CaseAssetTemplateService service;
 public CaseAssetTemplateController(CaseAssetTemplateService service){this.service=service;}
 @GetMapping("/{catalogId}/template") @RequiresPermissions("CASE_ASSET:READ")
 public ResponseEntity<byte[]> template(@PathVariable String catalogId,@RequestParam String type,@RequestParam(required=false) String sourceProjectId){
  var template=service.template(sourceProjectId,catalogId,type);
  return ResponseEntity.ok().contentType(MediaType.parseMediaType(template.contentType())).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+template.fileName()+"\"").body(template.bytes());
 }
}
