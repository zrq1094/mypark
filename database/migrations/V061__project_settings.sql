ALTER TABLE park_project
  ADD COLUMN release_days INT NOT NULL DEFAULT 90,
  ADD COLUMN province VARCHAR(1) NOT NULL DEFAULT '湘',
  ADD COLUMN cancel_allowed BOOLEAN NOT NULL DEFAULT true,
  ADD COLUMN money_digits INT NOT NULL DEFAULT 0,
  ADD COLUMN other_seconds INT NOT NULL DEFAULT 5,
  ADD COLUMN same_seconds INT NOT NULL DEFAULT 3,
  ADD COLUMN recent_enabled BOOLEAN NOT NULL DEFAULT false,
  ADD COLUMN recent_hours INT NOT NULL DEFAULT 24,
  ADD COLUMN debt_notice BOOLEAN NOT NULL DEFAULT false;

ALTER TABLE park_lane_gate_rule DROP CHECK chk_no_entry_minutes,
 ADD CONSTRAINT chk_no_entry_inherit CHECK (
   (no_entry_mode='RECENT' AND recent_minutes IS NOT NULL AND recent_minutes BETWEEN 1 AND 5256000 AND minimum_cents IS NULL)
   OR (no_entry_mode='MINIMUM' AND minimum_cents IS NOT NULL AND minimum_cents>0 AND recent_minutes IS NULL)
   OR (no_entry_mode IN ('AUTO','DENY','INHERIT') AND recent_minutes IS NULL AND minimum_cents IS NULL)
 );
