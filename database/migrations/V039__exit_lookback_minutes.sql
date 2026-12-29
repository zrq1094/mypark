ALTER TABLE park_lane_gate_rule ADD recent_minutes INT NULL;
UPDATE park_lane_gate_rule SET recent_minutes=recent_hours*60 WHERE recent_hours IS NOT NULL;
ALTER TABLE park_lane_gate_rule
 DROP CHECK chk_no_entry_policy,
 DROP COLUMN recent_hours,
 ADD CONSTRAINT chk_no_entry_minutes CHECK (
   (no_entry_mode='RECENT' AND recent_minutes IS NOT NULL AND recent_minutes BETWEEN 1 AND 5256000 AND minimum_cents IS NULL)
   OR (no_entry_mode='MINIMUM' AND minimum_cents IS NOT NULL AND minimum_cents>0 AND recent_minutes IS NULL)
   OR (no_entry_mode IN ('AUTO','DENY') AND recent_minutes IS NULL AND minimum_cents IS NULL)
 );
