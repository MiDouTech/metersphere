ALTER TABLE business_asset_version
 ADD COLUMN schema_version VARCHAR(16) NOT NULL DEFAULT '1.0';
ALTER TABLE business_asset_version
 ADD COLUMN publication_state VARCHAR(24) NOT NULL DEFAULT 'LEGACY';
ALTER TABLE business_asset_version
 ADD COLUMN knowledge_hash VARCHAR(64) NULL;
CREATE INDEX idx_business_knowledge_publication ON business_asset_version(asset_id,publication_state,version_no);
CREATE TABLE business_knowledge_draft (
 id VARCHAR(64) PRIMARY KEY, organization_id VARCHAR(64) NOT NULL,
 actor_id VARCHAR(64) NOT NULL, source_project_id VARCHAR(64) NOT NULL,
 asset_id VARCHAR(64) NULL, schema_version VARCHAR(16) NOT NULL,
 revision INT NOT NULL, state VARCHAR(24) NOT NULL, payload_json LONGTEXT NOT NULL,
 published_version_id VARCHAR(64) NULL, create_time BIGINT NOT NULL, update_time BIGINT NOT NULL,
 KEY idx_knowledge_drafts(organization_id,actor_id,update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE business_knowledge_operation (
 organization_id VARCHAR(64) NOT NULL, actor_id VARCHAR(64) NOT NULL,
 operation VARCHAR(32) NOT NULL, request_id VARCHAR(128) NOT NULL,
 request_hash VARCHAR(64) NOT NULL, response_json LONGTEXT NOT NULL, create_time BIGINT NOT NULL,
 PRIMARY KEY(organization_id,actor_id,operation,request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE business_knowledge_migration (
 id VARCHAR(64) PRIMARY KEY, organization_id VARCHAR(64) NOT NULL, actor_id VARCHAR(64) NOT NULL,
 source_project_id VARCHAR(64) NOT NULL, revision INT NOT NULL, state VARCHAR(24) NOT NULL,
 preview_hash VARCHAR(64) NOT NULL, plan_json LONGTEXT NOT NULL,
 create_time BIGINT NOT NULL, update_time BIGINT NOT NULL,
 KEY idx_knowledge_migration_org(organization_id,actor_id,create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE business_knowledge_migration_item (
 batch_id VARCHAR(64) NOT NULL, source_version_id VARCHAR(64) NOT NULL,
 source_hash VARCHAR(64) NOT NULL, state VARCHAR(24) NOT NULL,
 knowledge_version_id VARCHAR(64) NULL, record_id VARCHAR(64) NULL,
 error_code VARCHAR(64) NULL, update_time BIGINT NOT NULL,
 PRIMARY KEY(batch_id,source_version_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
