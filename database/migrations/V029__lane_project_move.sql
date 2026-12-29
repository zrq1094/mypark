-- Keep device ownership consistent when a lane is reassigned within its tenant.
ALTER TABLE park_device
    DROP FOREIGN KEY fk_park_device_lane,
    ADD CONSTRAINT fk_park_device_lane_move FOREIGN KEY (tenant_id, project_id, lane_id)
        REFERENCES park_lane (tenant_id, project_id, id) ON UPDATE CASCADE;
