package io.metersphere.agent.service;
import io.metersphere.agent.dto.TestAssetVersionDTO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service
public class DataAssetPublicationService {
  private final DataAssetService data;
  private final GlobalAssetAccess global;
  private final AgentBusinessAccess access;
  private final TestAssetVersionService versions;
  public DataAssetPublicationService(DataAssetService data,GlobalAssetAccess global,AgentBusinessAccess access,TestAssetVersionService versions){this.data=data;this.global=global;this.access=access;this.versions=versions;}
  @Transactional(rollbackFor=Exception.class)
  public TestAssetVersionDTO publish(String projectId,String id,String versionId) {
    var scope = global.authorize(projectId, "TEST_DATA_ASSET:READ");
    if (!access.userHasPermission(scope.actorId(), projectId, "TEST_ASSET_VERSION:MANAGE"))
      throw AgentBusinessAccess.denied();
    var resolved = data.resolveForProject(projectId, id, versionId);
    var snapshot = new java.util.LinkedHashMap<String, Object>();
    snapshot.put("format", resolved.get("format"));
    snapshot.put("content", resolved.get("content"));
    snapshot.put("dataVersionId", resolved.get("versionId"));
    snapshot.putAll(data.executionFields(resolved));
    return versions.publish(
        projectId,
        "DATASET",
        id,
        resolved.get("versionId").toString(),
        io.metersphere.sdk.util.JSON.toJSONString(snapshot),
        scope.actorId());
  }
}
