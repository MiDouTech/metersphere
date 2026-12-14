package io.metersphere.agent.service;

import io.metersphere.agent.dto.AgentTestDataLeaseDTO;
import io.metersphere.project.service.FileMetadataService;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.system.uid.IDGenerator;
import jakarta.annotation.Resource;
import java.security.SecureRandom;
import java.util.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AgentTestDataLeaseService {
  @Resource private JdbcTemplate jdbc;
  @Resource private AgentTestDataCleanupService cleanup;
  @Resource private FileMetadataService fileMetadataService;
  @Resource private AgentExecutionPreflightService preflightService;
  @Resource private GlobalAssetAccess globalAssetAccess;
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final int MAX_DATASET_SNAPSHOT_BYTES = 20 * 1024 * 1024;

  @Transactional(rollbackFor = Exception.class)
  public AgentTestDataLeaseDTO acquire(String taskId, String datasetId, String key, long ttl) {
    if (StringUtils.isAnyBlank(taskId, datasetId, key) || ttl < 1000 || ttl > 86_400_000)
      throw new MSException("TEST_DATA_LEASE_REQUEST_INVALID");
    Map<String, Object> task =
        jdbc.queryForMap(
            "SELECT project_id,current_execution_id,status,preflight_id FROM ai_execution_task"
                + " WHERE id=?",
            taskId);
    String execution = (String) task.get("current_execution_id");
    if (StringUtils.isBlank(execution)
        || !List.of("PREPARING_BROWSER", "RUNNING").contains(task.get("status")))
      throw new MSException("TEST_DATA_LEASE_TASK_NOT_ACTIVE");
    if (StringUtils.isBlank((String) task.get("preflight_id")))
      throw new MSException("TEST_DATA_PREFLIGHT_REQUIRED");
    var frozen =
        preflightService.assertFrozenExecutableAsset(
            (String) task.get("preflight_id"), "DATASET", datasetId);
    byte[] snapshot;
    String contentType;
    Long globalVersion =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM data_asset_version WHERE id=? AND asset_id=?",
            Long.class,
            frozen.getSourceVersion(),
            datasetId);
    if (globalVersion != null && globalVersion > 0) {
      if (StringUtils.isAnyBlank(frozen.getContentSnapshot(), frozen.getContentHash()))
        throw new MSException("TEST_DATA_SNAPSHOT_INTEGRITY_FAILED");
      snapshot = frozen.getContentSnapshot().getBytes(java.nio.charset.StandardCharsets.UTF_8);
      if (!DigestUtils.sha256Hex(snapshot).equals(frozen.getContentHash()))
        throw new MSException("TEST_DATA_SNAPSHOT_INTEGRITY_FAILED");
      var actors =
          jdbc.queryForList(
              "SELECT actor_id FROM ai_execution_preflight WHERE id=? AND task_id=? AND"
                  + " project_id=? AND status='PASSED' FOR UPDATE",
              String.class,
              task.get("preflight_id"),
              taskId,
              task.get("project_id"));
      if (actors.size() != 1 || StringUtils.isBlank(actors.getFirst()))
        throw new MSException("TEST_DATA_PREFLIGHT_BINDING_INVALID");
      var scope =
          globalAssetAccess.authorizeForActor(
              (String) task.get("project_id"), actors.getFirst(), "TEST_DATA_ASSET:READ");
      var available =
          jdbc.queryForList(
              "SELECT a.name,v.metadata_json AS metadataJson,v.parse_status AS parseStatus FROM data_asset a JOIN data_asset_version v ON v.id=a.current_version_id AND v.asset_id=a.id WHERE a.id=? AND a.organization_id=? AND a.deleted=0 FOR UPDATE",
              datasetId,
              scope.organizationId());
      if (available.size() != 1) throw new MSException("TEST_DATASET_NOT_AVAILABLE");
      requireReusable(available.getFirst());
      if(!jdbc.queryForList("SELECT asset_id FROM data_asset_source_quarantine WHERE asset_id=? AND restored=0 FOR UPDATE",datasetId).isEmpty())
        throw new MSException("TEST_DATASET_NOT_AVAILABLE");
      var selected=jdbc.queryForList("SELECT metadata_json AS metadataJson,parse_status AS parseStatus FROM data_asset_version WHERE id=? AND asset_id=? FOR UPDATE",frozen.getSourceVersion(),datasetId);
      if(selected.size()!=1)throw new MSException("TEST_DATASET_NOT_AVAILABLE");
      requireReusable(selected.getFirst());
      contentType = MediaType.APPLICATION_JSON_VALUE;
    } else {
      // Existing lease snapshots remain readable; new leases require governed data.
      throw new MSException("TEST_DATASET_NOT_AVAILABLE");
    }
    String token = token(),
        id = IDGenerator.nextStr(),
        namespace =
            "ai/" + taskId + "/" + execution + "/" + DigestUtils.sha256Hex(key).substring(0, 16);
    long now = System.currentTimeMillis();
    try {
      jdbc.update(
          "INSERT INTO"
              + " ai_test_data_lease(id,task_id,execution_id,project_id,dataset_id,data_key,namespace,content_snapshot,content_type,content_sha256,status,lease_token_hash,expires_at,version,create_time,update_time)"
              + " VALUES (?,?,?,?,?,?,?,?,?,?,'ACTIVE',?,?,0,?,?)",
          id,
          taskId,
          execution,
          task.get("project_id"),
          datasetId,
          key,
          namespace,
          snapshot,
          contentType,
          DigestUtils.sha256Hex(snapshot),
          DigestUtils.sha256Hex(token),
          now + ttl,
          now,
          now);
    } catch (DuplicateKeyException ex) {
      throw new MSException("TEST_DATA_ALREADY_LEASED");
    }
    return map(jdbc.queryForMap("SELECT * FROM ai_test_data_lease WHERE id=?", id), token);
  }

  private static void requireReusable(Map<String,Object> row) {
    var metadata=DataAssetMetadata.decodeStored(row.get("metadataJson"));
    Object name=row.containsKey("name")?row.get("name"):metadata.get("name");
    if(!Set.of("READY","SUCCESS").contains(Objects.toString(row.get("parseStatus"),""))
        ||!"REUSABLE".equals(DataAssetMetadata.reuseState(name,metadata.get("reuse"))))
      throw new MSException("TEST_DATASET_NOT_AVAILABLE");
  }

  @Transactional(rollbackFor = Exception.class)
  public AgentTestDataLeaseDTO heartbeat(String id, String token, long ttl) {
    if (ttl < 1000 || ttl > 86_400_000) throw new MSException("TEST_DATA_LEASE_TTL_INVALID");
    long now = System.currentTimeMillis();
    int n =
        jdbc.update(
            "UPDATE ai_test_data_lease SET expires_at=?,update_time=?,version=version+1 WHERE id=?"
                + " AND status='ACTIVE' AND expires_at>? AND lease_token_hash=?",
            now + ttl,
            now,
            id,
            now,
            DigestUtils.sha256Hex(StringUtils.defaultString(token)));
    if (n != 1) throw new MSException("TEST_DATA_LEASE_INVALID_OR_EXPIRED");
    return map(jdbc.queryForMap("SELECT * FROM ai_test_data_lease WHERE id=?", id), null);
  }

  public void assertExecution(String id, String executionId) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(1) FROM ai_test_data_lease WHERE id=? AND execution_id=?",
            Integer.class,
            id,
            executionId);
    if (count == null || count != 1) throw new MSException("TEST_DATA_LEASE_NOT_ACCESSIBLE");
  }

  public ResponseEntity<byte[]> content(String id, String token, String executionId) {
    Map<String, Object> lease = jdbc.queryForMap("SELECT * FROM ai_test_data_lease WHERE id=?", id);
    if (!executionId.equals(lease.get("execution_id"))
        || !"ACTIVE".equals(lease.get("status"))
        || ((Number) lease.get("expires_at")).longValue() <= System.currentTimeMillis()
        || !DigestUtils.sha256Hex(StringUtils.defaultString(token))
            .equals(lease.get("lease_token_hash")))
      throw new MSException("TEST_DATA_LEASE_INVALID_OR_EXPIRED");
    byte[] snapshot = (byte[]) lease.get("content_snapshot");
    if (snapshot == null || snapshot.length == 0)
      throw new MSException("TEST_DATA_SNAPSHOT_NOT_AVAILABLE");
    String expected = (String) lease.get("content_sha256");
    if (!DigestUtils.sha256Hex(snapshot).equals(expected))
      throw new MSException("TEST_DATA_SNAPSHOT_INTEGRITY_FAILED");
    MediaType type;
    try {
      type =
          MediaType.parseMediaType(
              StringUtils.defaultIfBlank(
                  (String) lease.get("content_type"), MediaType.APPLICATION_OCTET_STREAM_VALUE));
    } catch (Exception ignored) {
      type = MediaType.APPLICATION_OCTET_STREAM;
    }
    return ResponseEntity.ok()
        .contentType(type)
        .contentLength(snapshot.length)
        .header("X-Test-Data-Namespace", (String) lease.get("namespace"))
        .header("X-Test-Data-Key", (String) lease.get("data_key"))
        .body(snapshot);
  }

  @Transactional(rollbackFor = Exception.class)
  public void release(String id, String token) {
    long now = System.currentTimeMillis();
    int n =
        jdbc.update(
            "UPDATE ai_test_data_lease SET"
                + " status='RELEASED',released_at=?,update_time=?,version=version+1 WHERE id=? AND"
                + " status='ACTIVE' AND lease_token_hash=?",
            now,
            now,
            id,
            DigestUtils.sha256Hex(StringUtils.defaultString(token)));
    if (n != 1) throw new MSException("TEST_DATA_LEASE_INVALID");
    String cleanupId = cleanup.enqueue(id, "DATASET");
    cleanup.execute(cleanupId);
  }

  @Transactional(rollbackFor = Exception.class)
  public int releaseForExecution(String executionId) {
    List<String> ids =
        jdbc.queryForList(
            "SELECT id FROM ai_test_data_lease WHERE execution_id=? AND status='ACTIVE' FOR UPDATE",
            String.class,
            executionId);
    long now = System.currentTimeMillis();
    for (String id : ids) {
      jdbc.update(
          "UPDATE ai_test_data_lease SET"
              + " status='RELEASED',released_at=?,update_time=?,version=version+1 WHERE id=? AND"
              + " status='ACTIVE'",
          now,
          now,
          id);
      String cleanupId = cleanup.enqueue(id, "DATASET");
      cleanup.execute(cleanupId);
    }
    return ids.size();
  }

  @Scheduled(fixedDelayString = "${agent.execution.data-lease-reclaim-ms:30000}")
  @Transactional(rollbackFor = Exception.class)
  public int reclaimExpired() {
    long now = System.currentTimeMillis();
    List<String> ids =
        jdbc.queryForList(
            "SELECT id FROM ai_test_data_lease WHERE status='ACTIVE' AND expires_at<=? FOR UPDATE",
            String.class,
            now);
    for (String id : ids) {
      jdbc.update(
          "UPDATE ai_test_data_lease SET"
              + " status='EXPIRED',released_at=?,update_time=?,version=version+1 WHERE id=? AND"
              + " status='ACTIVE'",
          now,
          now,
          id);
      String cleanupId = cleanup.enqueue(id, "DATASET");
      cleanup.execute(cleanupId);
    }
    return ids.size();
  }

  private String token() {
    byte[] b = new byte[32];
    RANDOM.nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }

  private AgentTestDataLeaseDTO map(Map<String, Object> r, String token) {
    AgentTestDataLeaseDTO d = new AgentTestDataLeaseDTO();
    d.setId((String) r.get("id"));
    d.setTaskId((String) r.get("task_id"));
    d.setExecutionId((String) r.get("execution_id"));
    d.setProjectId((String) r.get("project_id"));
    d.setDatasetId((String) r.get("dataset_id"));
    d.setDataKey((String) r.get("data_key"));
    d.setNamespace((String) r.get("namespace"));
    d.setStatus((String) r.get("status"));
    d.setLeaseToken(token);
    d.setExpiresAt(((Number) r.get("expires_at")).longValue());
    d.setReleasedAt(
        r.get("released_at") == null ? null : ((Number) r.get("released_at")).longValue());
    d.setVersion(((Number) r.get("version")).intValue());
    return d;
  }
}
