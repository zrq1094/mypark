ALTER TABLE park_camera_led
    ADD COLUMN board_type VARCHAR(32) NOT NULL DEFAULT 'S100',
    DROP PRIMARY KEY,
    ADD PRIMARY KEY(tenant_id,project_id,lane_id,device_id,serial,board_type);
