ALTER TABLE park_lane ADD COLUMN hx_entry_enabled_at DATETIME(3) NULL;
UPDATE park_lane l
JOIN park_device d ON d.tenant_id=l.tenant_id AND d.project_id=l.project_id AND d.lane_id=l.id
JOIN park_camera_lane_control g ON g.tenant_id=d.tenant_id AND g.project_id=d.project_id
 AND g.lane_id=d.lane_id AND g.device_id=d.id AND g.serial=d.code
SET l.hx_entry_enabled_at=g.enabled_at
WHERE l.direction='ENTRY' AND d.brand='HX' AND d.position='PRIMARY' AND d.deleted=0 AND l.deleted=0;
