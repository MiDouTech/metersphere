ALTER TABLE external_executor_event ADD event_sequence BIGINT NULL;
CREATE UNIQUE INDEX uk_executor_event_sequence ON external_executor_event(session_id,event_sequence);
CREATE TABLE agent_run_lifecycle (
 session_id VARCHAR(64) PRIMARY KEY,
 title VARCHAR(255) NOT NULL,
 previous_session_id VARCHAR(64) NULL,
 phase VARCHAR(24) NOT NULL DEFAULT 'PREPARING',
 outcome VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
 scope_json LONGTEXT NOT NULL,
 materials_json LONGTEXT NULL,
 result_json LONGTEXT NULL,
 knowledge_json LONGTEXT NULL,
 revision INT NOT NULL DEFAULT 1,
 execution_started_at BIGINT NULL,
 finished_at BIGINT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE agent_run_operation (
 session_id VARCHAR(64) NOT NULL,
 request_id VARCHAR(128) NOT NULL,
 action VARCHAR(24) NOT NULL,
 request_hash VARCHAR(64) NOT NULL,
 payload_json LONGTEXT NOT NULL,
 create_time BIGINT NOT NULL,
 PRIMARY KEY(session_id,request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE agent_run_submission (
 submission_id VARCHAR(64) PRIMARY KEY,
 session_id VARCHAR(64) NOT NULL,
 create_time BIGINT NOT NULL,
 KEY idx_run_submission(session_id,create_time,submission_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
