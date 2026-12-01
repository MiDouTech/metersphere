package io.metersphere.agent.controller;

import io.metersphere.agent.dto.BusinessAssetSubmission;
import io.metersphere.agent.service.BusinessAssetService;
import io.metersphere.agent.service.BusinessKnowledgeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Authorization lives in the application service for both browser and Agent Token callers. */
@RestController
@RequestMapping({"/business-assets", "/api/business-assets"})
public class BusinessAssetController {
  private final BusinessAssetService service;
  private final BusinessKnowledgeService knowledge;

  public BusinessAssetController(BusinessAssetService service, BusinessKnowledgeService knowledge) {
    this.service = service;
    this.knowledge = knowledge;
  }

  @GetMapping
  public List<Map<String, Object>> list(
      @RequestParam(required = false) String projectId,
      @RequestParam(defaultValue = "") String keyword,
      @RequestParam(defaultValue = "false") boolean archived) {
    return knowledge.browserList(projectId, keyword, archived);
  }

  @GetMapping("/legacy-unassigned")
  public List<Map<String, Object>> legacy(@RequestParam String projectId) {
    return knowledge.legacyInventory(projectId);
  }

  public record LegacyImport(@NotBlank String projectId) {}

  @PostMapping("/legacy/{id}/import")
  public Map<String, String> legacyImport(
      @PathVariable String id, @Valid @RequestBody LegacyImport r) {
    return knowledge.importLegacy(r.projectId(), id,"legacy-import:"+id).entrySet().stream()
        .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,e->String.valueOf(e.getValue())));
  }

  @GetMapping("/{id}")
  public Map<String, Object> detail(
      @RequestParam(required = false) String projectId, @PathVariable String id) {
    return knowledge.browserDetail(projectId, id);
  }

  @GetMapping("/{id}/versions")
  public List<Map<String, Object>> versions(
      @RequestParam(required = false) String projectId, @PathVariable String id) {
    return knowledge.browserVersions(projectId, id);
  }

  @PostMapping
  public Map<String, Object> submit(@RequestBody Map<String,Object> request) {
    return knowledge.upload(request);
  }

  public record Merge(
      @Min(0) int sourceRevision,
      @Valid @jakarta.validation.constraints.NotNull BusinessAssetSubmission target) {}

  @PostMapping("/{id}/merge")
  public Map<String, Object> merge(@PathVariable String id, @Valid @RequestBody Merge request) {
    // Old Markdown merge input is retained as a draft, never silently promoted to pure knowledge.
    Map<String,Object> payload=io.metersphere.sdk.util.JSON.parseObject(io.metersphere.sdk.util.JSON.toJSONString(request.target()),new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){});
    payload.put("mergeSourceAssetId",id);payload.put("mergeSourceRevision",request.sourceRevision());
    return knowledge.draft(payload);
  }

  public record Selection(
      String projectId,
      @NotBlank String versionId,
      @Min(0) int revision,
      @NotBlank @Size(max = 500) String reason) {}

  @PostMapping("/{id}/current-version")
  public void select(@PathVariable String id, @Valid @RequestBody Selection request) {
    knowledge.browserSelect(
        request.projectId(), id, request.versionId(), request.revision(), request.reason());
  }

  public record Archive(
      String projectId,
      boolean archived,
      @Min(0) int revision,
      @NotBlank @Size(max = 500) String reason) {}

  @PostMapping("/{id}/archive")
  public void archive(@PathVariable String id, @Valid @RequestBody Archive request) {
    service.archive(
        request.projectId(), id, request.archived(), request.revision(), request.reason());
  }
}
