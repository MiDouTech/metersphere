CREATE TABLE IF NOT EXISTS ai_personal_handoff (
    seq BIGINT AUTO_INCREMENT PRIMARY KEY,
    ref_id VARCHAR(36) NOT NULL UNIQUE,
    project_id VARCHAR(64) NOT NULL,
    owner_id VARCHAR(64) NOT NULL,
    task_id VARCHAR(64) NOT NULL,
    task_version INT NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    previous_ref VARCHAR(36),
    expires_at BIGINT NOT NULL,
    state VARCHAR(16) NOT NULL,
    changed_at BIGINT NOT NULL,
    UNIQUE (owner_id, request_id),
    INDEX idx_personal_handoff_task (task_id, seq)
);
