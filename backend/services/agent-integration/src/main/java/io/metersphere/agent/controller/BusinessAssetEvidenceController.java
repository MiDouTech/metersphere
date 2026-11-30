package io.metersphere.agent.controller;

import io.metersphere.agent.service.ExternalExecutorService;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Asset visibility and exact immutable-version reference are checked before resolving evidence. */
@RestController
@RequestMapping({"/business-assets", "/api/business-assets"})
public class BusinessAssetEvidenceController {
  private final ExternalExecutorService service;

  public BusinessAssetEvidenceController(ExternalExecutorService service) {
    this.service = service;
  }

  @GetMapping("/{assetId}/versions/{versionId}/evidence/{evidenceId}")
  public ResponseEntity<Map<String, String>> evidence(
      @PathVariable String assetId,
      @PathVariable String versionId,
      @PathVariable String evidenceId,
      @RequestParam(required = false) String projectId) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(service.businessAssetEvidence(projectId, assetId, versionId, evidenceId));
  }
}
