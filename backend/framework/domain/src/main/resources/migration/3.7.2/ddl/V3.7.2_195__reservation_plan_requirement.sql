ALTER TABLE agent_business_reservation ADD COLUMN plan_id VARCHAR(64) NULL;
ALTER TABLE agent_business_reservation ADD COLUMN case_id VARCHAR(64) NULL;
ALTER TABLE agent_business_reservation ADD COLUMN case_revision BIGINT NULL;

ALTER TABLE agent_business_reservation ADD CONSTRAINT ck_reservation_plan_requirement CHECK (
    (plan_id IS NULL AND case_id IS NULL AND case_revision IS NULL)
    OR (plan_id IS NOT NULL AND case_id IS NOT NULL AND case_revision IS NOT NULL AND case_revision > 0)
);
CREATE INDEX idx_reservation_plan_requirement ON agent_business_reservation
    (organization_id, project_id, plan_id, case_id, case_revision, asset_id, version_id, state);
