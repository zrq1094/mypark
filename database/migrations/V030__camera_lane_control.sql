-- No cameras are implicitly commissioned by this migration.
CREATE TABLE park_camera_lane_control (
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    lane_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    serial VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    enabled_at DATETIME(3) NOT NULL,
    PRIMARY KEY (tenant_id, project_id, lane_id, device_id)
);
