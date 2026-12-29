CREATE TABLE park_camera_led (
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    lane_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    serial VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    channel_no TINYINT NOT NULL,
    address_no SMALLINT NOT NULL,
    voice BOOLEAN NOT NULL,
    seconds_on TINYINT NOT NULL,
    PRIMARY KEY (tenant_id,project_id,lane_id,device_id,serial)
);
