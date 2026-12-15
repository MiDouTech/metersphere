CREATE TABLE agent_manual_status_history (
    id VARCHAR(64) PRIMARY KEY,
    project_id VARCHAR(64) NOT NULL,
    case_id VARCHAR(64) NOT NULL,
    plan_id VARCHAR(64) NOT NULL,
    relation_id VARCHAR(64) NOT NULL,
    before_status VARCHAR(32) NOT NULL,
    after_status VARCHAR(32) NOT NULL,
    operator_id VARCHAR(64) NOT NULL,
    operation_id VARCHAR(64) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    changed_at BIGINT NOT NULL,
    INDEX idx_manual_status_target(project_id,case_id,relation_id,changed_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE agent_manual_status_current (
    case_id VARCHAR(64) NOT NULL,
    relation_id VARCHAR(64) NOT NULL,
    source_time BIGINT NULL,
    source_result VARCHAR(32) NULL,
    target_time BIGINT NULL,
    target_result VARCHAR(32) NOT NULL,
    operation_id VARCHAR(64) NOT NULL,
    PRIMARY KEY(case_id,relation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE OR REPLACE SQL SECURITY INVOKER VIEW plan_functional_case_effective AS
SELECT r.id,r.test_plan_id,r.functional_case_id,r.create_time,r.create_user,
       r.execute_user,r.pos,r.test_plan_collection_id,
       CASE WHEN p.status='ARCHIVED' OR m.operation_id IS NOT NULL THEN r.last_exec_time ELSE c.last_execute_time END AS last_exec_time,
       CASE WHEN p.status='ARCHIVED' OR m.operation_id IS NOT NULL THEN r.last_exec_result
            ELSE COALESCE(NULLIF(NULLIF(c.last_execute_result,''),'-'),'PENDING') END AS last_exec_result,
       CASE WHEN m.operation_id IS NOT NULL THEN 'MANUAL_ADJUSTMENT' END AS status_source
FROM test_plan_functional_case r
JOIN test_plan p ON p.id=r.test_plan_id
JOIN functional_case c ON c.id=r.functional_case_id
LEFT JOIN agent_manual_status_current m ON m.case_id=c.id AND m.relation_id=r.id
 AND m.source_time <=> c.last_execute_time AND m.source_result <=> c.last_execute_result
 AND m.target_time <=> r.last_exec_time AND m.target_result=r.last_exec_result;
