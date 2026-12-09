ALTER TABLE agent_run_lifecycle ADD wait_json LONGTEXT NULL;
ALTER TABLE agent_run_lifecycle ADD checkpoint_id VARCHAR(128) NULL;
CREATE TABLE agent_run_knowledge_job (
 session_id VARCHAR(64) PRIMARY KEY,
 project_id VARCHAR(64) NOT NULL,
 state VARCHAR(24) NOT NULL,
 revision INT NOT NULL DEFAULT 1,
 attempts INT NOT NULL DEFAULT 0,
 next_retry_at BIGINT NOT NULL DEFAULT 0,
 lease_owner VARCHAR(64) NULL,
 lease_expires_at BIGINT NULL,
 lease_token_hash VARCHAR(64) NULL,
 last_error_category VARCHAR(64) NULL,
 last_failure_stage VARCHAR(64) NULL,
 create_time BIGINT NOT NULL,
 update_time BIGINT NOT NULL,
 KEY idx_run_knowledge_pending(state,next_retry_at,session_id),
 KEY idx_run_knowledge_project(project_id,state,update_time,session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE agent_run_checkpoint (
 session_id VARCHAR(64) NOT NULL,
 checkpoint_id VARCHAR(128) NOT NULL,
 request_id VARCHAR(128) NOT NULL,
 scope_hash VARCHAR(64) NOT NULL,
 payload_json LONGTEXT NOT NULL,
 create_time BIGINT NOT NULL,
 PRIMARY KEY(session_id,checkpoint_id),
 UNIQUE KEY uk_run_checkpoint_request(session_id,request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
