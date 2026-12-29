ALTER TABLE park_device ADD COLUMN board_type VARCHAR(32) NOT NULL DEFAULT 'NONE' AFTER brand;

UPDATE park_device d
JOIN park_camera_led c ON c.tenant_id=d.tenant_id AND c.project_id=d.project_id
    AND c.lane_id=d.lane_id AND c.device_id=d.id AND c.serial=d.code
SET d.board_type='S100'
WHERE d.brand='HX' AND d.deleted=0;
