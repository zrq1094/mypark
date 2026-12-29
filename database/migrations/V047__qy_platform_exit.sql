-- A verified primary camera may follow the configured exit direction only after explicit commissioning.
ALTER TABLE park_camera_lane_control
    ADD COLUMN qy_platform_exit BOOLEAN NOT NULL DEFAULT FALSE;
