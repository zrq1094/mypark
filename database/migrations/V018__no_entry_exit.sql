ALTER TABLE park_lane_gate_rule
 ADD no_entry_mode VARCHAR(12) NOT NULL DEFAULT 'DENY',
 ADD recent_hours INT NULL,
 ADD minimum_cents BIGINT NULL,
 ADD CONSTRAINT chk_no_entry_policy CHECK (
   (no_entry_mode='RECENT' AND recent_hours IS NOT NULL AND recent_hours>0 AND minimum_cents IS NULL)
   OR (no_entry_mode='MINIMUM' AND minimum_cents IS NOT NULL AND minimum_cents>0 AND recent_hours IS NULL)
   OR (no_entry_mode IN ('AUTO','DENY') AND recent_hours IS NULL AND minimum_cents IS NULL)
 );
-- An exit without a recorded entry is not counted as an occupied space.
ALTER TABLE park_session MODIFY entry_lane_id BIGINT NULL, MODIFY entry_at DATETIME(3) NULL,
 ADD billing_start_at DATETIME(3) NULL;
-- Fixed minimum charges have no time-based fee rule.
ALTER TABLE park_order MODIFY rule_version_id BIGINT NULL;
ALTER TABLE park_pass_record ADD INDEX idx_confirmed_exit(tenant_id,project_id,plate_no,decision,occurred_at);
