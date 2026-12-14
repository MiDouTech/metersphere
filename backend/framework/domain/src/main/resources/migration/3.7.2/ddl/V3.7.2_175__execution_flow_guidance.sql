CREATE TABLE agent_execution_flow_plan (
  id VARCHAR(64) NOT NULL,
  project_id VARCHAR(64) NOT NULL,
  session_id VARCHAR(64) NOT NULL,
  revision INT NOT NULL DEFAULT 0,
  scope_hash VARCHAR(64) NOT NULL,
  protocol VARCHAR(32) NOT NULL,
  capabilities_json LONGTEXT NOT NULL,
  sealed TINYINT NOT NULL DEFAULT 0,
  create_time BIGINT NOT NULL,
  update_time BIGINT NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_flow_plan_source (project_id, session_id)
);

CREATE TABLE agent_execution_flow_item (
  plan_id VARCHAR(64) NOT NULL,
  item_key VARCHAR(128) NOT NULL,
  state VARCHAR(24) NOT NULL,
  attempt INT NOT NULL DEFAULT 1,
  payload_json LONGTEXT NOT NULL,
  update_time BIGINT NOT NULL,
  PRIMARY KEY (plan_id, item_key),
  KEY idx_flow_item_state (plan_id, state, item_key)
);

CREATE TABLE agent_execution_activity (
  id VARCHAR(64) NOT NULL,
  session_id VARCHAR(64) NOT NULL,
  client_event_id VARCHAR(128) NOT NULL,
  sequence BIGINT NOT NULL,
  received_at BIGINT NOT NULL,
  payload_hash VARCHAR(64) NOT NULL,
  payload_json LONGTEXT NOT NULL,
  observation_level VARCHAR(24) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_flow_activity_event (session_id, client_event_id),
  UNIQUE KEY uk_flow_activity_sequence (session_id, sequence),
  KEY idx_flow_activity_time (session_id, received_at)
);

CREATE TABLE agent_execution_advice (
  id VARCHAR(64) NOT NULL,
  session_id VARCHAR(64) NOT NULL,
  dedupe_key VARCHAR(64) NOT NULL,
  rule_id VARCHAR(64) NOT NULL,
  policy_version VARCHAR(64) NOT NULL,
  status VARCHAR(24) NOT NULL,
  revision INT NOT NULL DEFAULT 1,
  through_sequence BIGINT NOT NULL,
  payload_json LONGTEXT NOT NULL,
  expire_time BIGINT NOT NULL,
  create_time BIGINT NOT NULL,
  responded_at BIGINT NULL,
  PRIMARY KEY (id),
  KEY idx_flow_advice_pending (session_id, status, expire_time),
  KEY idx_flow_advice_dedupe (session_id, dedupe_key, create_time)
);

CREATE TABLE agent_execution_flow_receipt (
  project_id VARCHAR(64) NOT NULL,
  actor_id VARCHAR(64) NOT NULL,
  operation VARCHAR(64) NOT NULL,
  request_id VARCHAR(128) NOT NULL,
  request_hash VARCHAR(64) NOT NULL,
  result_json LONGTEXT NOT NULL,
  create_time BIGINT NOT NULL,
  PRIMARY KEY (project_id, actor_id, operation, request_id)
);

CREATE TABLE agent_execution_flow_policy (
  project_id VARCHAR(64) NOT NULL,
  revision INT NOT NULL DEFAULT 1,
  mode VARCHAR(16) NOT NULL DEFAULT 'OBSERVE',
  policy_json LONGTEXT NOT NULL,
  actor_id VARCHAR(64) NOT NULL,
  update_time BIGINT NOT NULL,
  PRIMARY KEY (project_id)
);
