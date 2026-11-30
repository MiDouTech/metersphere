package io.metersphere.agent.controller;
import io.metersphere.agent.dto.TestAssetVersionDTO;
import io.metersphere.agent.service.*;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping({"/test-data-assets", "/api/test-data-assets"})
public class DataAssetPublicationController {
  private final DataAssetPublicationService publication;
  @org.springframework.beans.factory.annotation.Autowired
  public DataAssetPublicationController(DataAssetPublicationService publication){this.publication=publication;}
  public DataAssetPublicationController(DataAssetService data,GlobalAssetAccess global,AgentBusinessAccess access,TestAssetVersionService versions){this(new DataAssetPublicationService(data,global,access,versions));}
  @PostMapping("/{id}/publish")
  public TestAssetVersionDTO publish(@PathVariable String id,@RequestParam String projectId,@RequestParam(required=false) String versionId){return publication.publish(projectId,id,versionId);}
}
