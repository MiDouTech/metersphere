CREATE TABLE agent_whitebox_report (
    project_id VARCHAR(64) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    fingerprint CHAR(64) NOT NULL,
    build_id VARCHAR(100) NOT NULL,
    created_at BIGINT NOT NULL,
    report_json LONGTEXT NOT NULL,
    PRIMARY KEY (project_id, request_id),
    INDEX idx_whitebox_time(project_id, created_at, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
