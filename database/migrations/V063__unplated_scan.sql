ALTER TABLE park_recognition
    ADD COLUMN scan_token CHAR(32) CHARACTER SET ascii COLLATE ascii_bin,
    ADD COLUMN scan_serial VARCHAR(128),
    ADD COLUMN scan_owner CHAR(64),
    ADD COLUMN scan_decision VARCHAR(40),
    ADD COLUMN issued_plate VARCHAR(24),
    ADD UNIQUE KEY uq_scan_token(scan_token),
    ADD UNIQUE KEY uq_issued_plate(tenant_id,project_id,issued_plate),
    ADD KEY idx_scan_owner(tenant_id,project_id,scan_owner,direction),
    ADD KEY idx_scan_latest(device_id,historical,id);
