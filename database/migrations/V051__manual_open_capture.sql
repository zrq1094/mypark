ALTER TABLE park_device_command
    ADD COLUMN capture_request VARCHAR(32) NULL,
    ADD COLUMN capture_image_id BIGINT NULL,
    ADD COLUMN capture_path VARCHAR(1024) NULL,
    ADD UNIQUE KEY uk_gate_capture_request (capture_request);
