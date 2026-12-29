CREATE TABLE park_s100_levels (
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    lane_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    serial VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    channel_no TINYINT NOT NULL,
    address_no SMALLINT NOT NULL,
    brightness TINYINT NULL,
    speech_volume TINYINT NULL,
    video_volume TINYINT NULL,
    timed_enabled BOOLEAN NULL,
    start_minute SMALLINT NULL,
    end_minute SMALLINT NULL,
    timed_volume TINYINT NULL,
    PRIMARY KEY (tenant_id,project_id,lane_id,device_id,serial,channel_no,address_no)
);
