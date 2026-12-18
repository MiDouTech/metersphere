CREATE TABLE functional_case_data_requirement (
    organization_id VARCHAR(64) NOT NULL,
    project_id VARCHAR(64) NOT NULL,
    case_id VARCHAR(64) NOT NULL,
    case_revision BIGINT NOT NULL,
    asset_id VARCHAR(64) NOT NULL,
    version_id VARCHAR(64) NOT NULL,
    quantity INT NOT NULL,
    job_id VARCHAR(64) NOT NULL,
    sheet_no INT NOT NULL,
    row_no INT NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (job_id,sheet_no,row_no),
    UNIQUE KEY uk_case_data_requirement(project_id,case_id,case_revision,asset_id),
    INDEX idx_data_requirement_version(organization_id,asset_id,version_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
