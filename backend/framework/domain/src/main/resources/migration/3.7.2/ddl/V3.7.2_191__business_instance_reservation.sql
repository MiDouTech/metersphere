CREATE TABLE agent_business_reservation (
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    organization_id VARCHAR(64) NOT NULL,
    project_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    asset_id VARCHAR(64) NOT NULL,
    version_id VARCHAR(64) NOT NULL,
    record_key VARCHAR(80) NOT NULL,
    system_ref VARCHAR(128) NOT NULL,
    environment_ref VARCHAR(128) NOT NULL,
    merchant_ref VARCHAR(128) NOT NULL,
    object_type VARCHAR(128) NOT NULL,
    instance_hash CHAR(64) NOT NULL,
    active_hash CHAR(64) NULL,
    state VARCHAR(24) NOT NULL,
    revision INT NOT NULL,
    created_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    UNIQUE KEY uk_business_instance_active(active_hash),
    INDEX idx_reservation_owner(organization_id,project_id,actor_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE agent_business_reservation_event (
    organization_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    project_id VARCHAR(64) NOT NULL,
    reservation_id VARCHAR(64) NOT NULL,
    fingerprint CHAR(64) NOT NULL,
    operation VARCHAR(24) NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (organization_id,actor_id,request_id),
    INDEX idx_business_reservation_events(reservation_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
