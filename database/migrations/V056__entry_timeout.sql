ALTER TABLE park_lane ADD COLUMN record_timeout_entry BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE park_pass_record
  ADD COLUMN entry_deadline DATETIME(3) NULL,
  ADD COLUMN record_timeout_entry BOOLEAN NOT NULL DEFAULT FALSE,
  ADD INDEX idx_entry_deadline (popup_timeout_at,decision,entry_deadline);
