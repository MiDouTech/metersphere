CREATE TABLE IF NOT EXISTS ai_mini_assistance (
    project_id VARCHAR(64) NOT NULL,
    execution_id VARCHAR(64) NOT NULL,
    revision INT NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    operation VARCHAR(16) NOT NULL,
    source_type VARCHAR(24) NOT NULL,
    assistance_id VARCHAR(64),
    artifact_id VARCHAR(64),
    digest VARCHAR(64),
    created_at BIGINT NOT NULL,
    PRIMARY KEY (execution_id, revision),
    UNIQUE (project_id, request_id),
    UNIQUE (project_id, digest)
);
