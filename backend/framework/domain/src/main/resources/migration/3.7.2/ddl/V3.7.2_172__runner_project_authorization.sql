CREATE TABLE ai_runner_project_scope
(
    runner_id          VARCHAR(64) NOT NULL,
    project_id         VARCHAR(64) NOT NULL,
    credential_access  BIT(1)      NOT NULL DEFAULT b'0',
    approved_by        VARCHAR(64) NOT NULL,
    create_time        BIGINT      NOT NULL,
    PRIMARY KEY (runner_id, project_id),
    KEY idx_ai_runner_project_scope_project (project_id, credential_access, runner_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci
  COMMENT = 'Project approvals and credential boundary for AI runners';

-- Existing organization-wide runner tokens receive no implicit project access.
-- Operators must re-register each runner with explicit projects and replace its token.
