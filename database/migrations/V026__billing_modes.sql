ALTER TABLE park_fee_rule_version
 ADD COLUMN billing_mode VARCHAR(16) NOT NULL DEFAULT 'LEGACY',
 ADD COLUMN rate_json TEXT NULL,
 ADD COLUMN billing_zone VARCHAR(50) NOT NULL DEFAULT 'Asia/Shanghai';
