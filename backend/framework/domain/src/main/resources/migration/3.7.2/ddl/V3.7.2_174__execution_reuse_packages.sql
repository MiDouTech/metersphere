CREATE TABLE ai_execution_package (
 id VARCHAR(64) PRIMARY KEY,
 project_id VARCHAR(64) NOT NULL,
 name VARCHAR(255) NOT NULL,
 current_version_id VARCHAR(64),
 revision INT NOT NULL DEFAULT 0,
 status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
 create_time BIGINT NOT NULL,
 update_time BIGINT NOT NULL,
 KEY idx_reuse_package_project (project_id,update_time)
);
CREATE TABLE ai_execution_package_version (
 id VARCHAR(64) PRIMARY KEY,
 package_id VARCHAR(64) NOT NULL,
 project_id VARCHAR(64) NOT NULL,
 manifest_json MEDIUMTEXT NOT NULL,
 bundle_hash VARCHAR(64),
 bundle_bytes MEDIUMBLOB,
 status VARCHAR(24) NOT NULL DEFAULT 'CANDIDATE',
 actor_id VARCHAR(64) NOT NULL,
 validation_source_json TEXT,
 create_time BIGINT NOT NULL,
 KEY idx_reuse_version_package (package_id,create_time)
);
CREATE TABLE ai_execution_reuse_receipt (
 id VARCHAR(64) PRIMARY KEY,
 project_id VARCHAR(64) NOT NULL,
 actor_id VARCHAR(64) NOT NULL,
 operation VARCHAR(64) NOT NULL,
 request_id VARCHAR(128) NOT NULL,
 input_hash VARCHAR(64) NOT NULL,
 response_json MEDIUMTEXT NOT NULL,
 create_time BIGINT NOT NULL,
 UNIQUE KEY uk_reuse_receipt (project_id,actor_id,operation,request_id)
);
CREATE TABLE ai_execution_reuse_progress (
 id VARCHAR(64) PRIMARY KEY,
 project_id VARCHAR(64) NOT NULL,
 source_type VARCHAR(32) NOT NULL,
 source_id VARCHAR(64) NOT NULL,
 revision INT NOT NULL DEFAULT 0,
 state_json MEDIUMTEXT NOT NULL,
 actor_id VARCHAR(64) NOT NULL,
 update_time BIGINT NOT NULL,
 UNIQUE KEY uk_reuse_progress_source (project_id,source_type,source_id)
);
CREATE TABLE ai_execution_package_upload (
 id VARCHAR(64) PRIMARY KEY,
 project_id VARCHAR(64) NOT NULL,
 version_id VARCHAR(64) NOT NULL,
 actor_id VARCHAR(64) NOT NULL,
 expected_hash VARCHAR(64) NOT NULL,
 expected_size INT NOT NULL,
 received_size INT NOT NULL DEFAULT 0,
 status VARCHAR(24) NOT NULL,
 expire_time BIGINT NOT NULL,
 create_time BIGINT NOT NULL
);
CREATE TABLE ai_execution_package_chunk (
 upload_id VARCHAR(64) NOT NULL,
 chunk_offset INT NOT NULL,
 chunk_hash VARCHAR(64) NOT NULL,
 payload MEDIUMBLOB NOT NULL,
 PRIMARY KEY(upload_id,chunk_offset)
);
CREATE TABLE ai_execution_progress_owner (
 project_id VARCHAR(64) NOT NULL,
 source_id VARCHAR(64) NOT NULL,
 owner_hash VARCHAR(64) NOT NULL,
 actor_id VARCHAR(64) NOT NULL,
 expire_time BIGINT NOT NULL,
 PRIMARY KEY(project_id,source_id)
);
CREATE TABLE ai_execution_progress_event (
 progress_id VARCHAR(64) NOT NULL,
 revision INT NOT NULL,
 request_id VARCHAR(128) NOT NULL,
 state_hash VARCHAR(64) NOT NULL,
 state_json MEDIUMTEXT NOT NULL,
 actor_id VARCHAR(64) NOT NULL,
 create_time BIGINT NOT NULL,
 PRIMARY KEY(progress_id,revision)
);
