package io.metersphere.agent.service;

/** Exact producer identity, never filename heuristics. The dataset attachment has a different id. */
public final class DataAssetSourcePolicy {
  private DataAssetSourcePolicy() {}
  public static String userFile(String alias) {
    if (!alias.matches("[a-z]+")) throw new IllegalArgumentException("Invalid SQL alias");
    return " NOT EXISTS (SELECT 1 FROM agent_execution_archive archive WHERE "
        + "CAST(archive.project_id AS BINARY(256))=CAST(" + alias + ".project_id AS BINARY(256)) AND CAST(" + alias
        + ".id AS BINARY(256))=CAST(CONCAT('arc-',archive.id) AS BINARY(256)))";
  }
}
