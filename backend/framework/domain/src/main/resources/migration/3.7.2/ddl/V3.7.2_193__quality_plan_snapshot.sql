CREATE TABLE agent_quality_plan_snapshot (
    project_id VARCHAR(64) NOT NULL,
    plan_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    captured_at BIGINT NOT NULL,
    counts_json JSON NOT NULL,
    PRIMARY KEY(project_id,plan_id,actor_id,request_id),
    INDEX idx_quality_history(project_id,plan_id,captured_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
