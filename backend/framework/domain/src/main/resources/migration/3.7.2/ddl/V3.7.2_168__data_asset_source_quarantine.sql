-- Reversible classification only: retain files, immutable versions and all references.
CREATE TABLE data_asset_source_quarantine (
 asset_id varchar(64) PRIMARY KEY,
 reason varchar(64) NOT NULL,
 create_time bigint NOT NULL,
 restored boolean NOT NULL DEFAULT false
);
INSERT INTO data_asset_source_quarantine(asset_id,reason,create_time)
SELECT DISTINCT s.asset_id,'EXECUTION_ARCHIVE_DOCUMENT',CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000 AS UNSIGNED)
FROM data_asset_source s
JOIN file_metadata f ON BINARY f.id=BINARY s.source_file_id AND BINARY f.project_id=BINARY s.source_project_id
JOIN agent_execution_archive a ON BINARY a.project_id=BINARY f.project_id AND BINARY f.id=BINARY CONCAT('arc-',a.id)
WHERE NOT EXISTS (
 SELECT 1 FROM data_asset_source other_source WHERE BINARY other_source.asset_id=BINARY s.asset_id
 AND NOT EXISTS (SELECT 1 FROM agent_execution_archive trusted WHERE BINARY trusted.project_id=BINARY other_source.source_project_id AND BINARY other_source.source_file_id=BINARY CONCAT('arc-',trusted.id))
) AND NOT EXISTS (
 SELECT 1 FROM data_asset_version v WHERE BINARY v.asset_id=BINARY s.asset_id
 AND NOT EXISTS (SELECT 1 FROM data_asset_source own WHERE BINARY own.asset_id=BINARY v.asset_id AND BINARY own.source_version_id=BINARY v.id)
);
-- Recovery: UPDATE data_asset_source_quarantine SET restored=true WHERE asset_id=?;

CREATE TABLE data_asset_source_restore_request (
 organization_id varchar(64) NOT NULL, actor_id varchar(64) NOT NULL,
 request_id varchar(128) NOT NULL, asset_id varchar(64) NOT NULL,
 expected_revision bigint NOT NULL, result_revision bigint NOT NULL,
 PRIMARY KEY(organization_id,actor_id,request_id)
);
