ALTER TABLE park_lane ADD COLUMN scan_key CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD UNIQUE KEY uq_lane_scan_key(scan_key);
