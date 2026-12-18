CREATE TABLE agent_quality_evidence_writeback (
    project_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    operation_id CHAR(36) NOT NULL,
    fingerprint CHAR(64) NOT NULL,
    plan_id VARCHAR(64) NOT NULL,
    relation_id VARCHAR(64) NOT NULL,
    case_id VARCHAR(64) NOT NULL,
    source_revision CHAR(64) NOT NULL,
    expectation VARCHAR(16) NOT NULL,
    execution_result VARCHAR(16) NOT NULL,
    missing_count INT NOT NULL,
    extra_count INT NOT NULL,
    duplicate_rows INT NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY(project_id,actor_id,request_id),
    INDEX idx_evidence_case(project_id,plan_id,relation_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
