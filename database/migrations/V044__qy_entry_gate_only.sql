-- Explicit commissioning for entry relay and prompts without a passage input.
-- Do not grant any device automatically or synthesize passage events.
ALTER TABLE park_camera_lane_control
    ADD COLUMN qy_entry_gate_only BOOLEAN NOT NULL DEFAULT FALSE;
