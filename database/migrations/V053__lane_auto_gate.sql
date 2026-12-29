-- Commissioning belongs to the lane. Retain only previously configured lanes.
ALTER TABLE park_lane ADD COLUMN auto_gate_enabled_at DATETIME(3) NULL;
UPDATE park_lane l
LEFT JOIN (
    SELECT tenant_id,project_id,lane_id,MAX(enabled_at) AS enabled_at
    FROM park_camera_lane_control GROUP BY tenant_id,project_id,lane_id
) old_gate ON old_gate.tenant_id=l.tenant_id AND old_gate.project_id=l.project_id AND old_gate.lane_id=l.id
SET l.auto_gate_enabled_at=COALESCE(l.hx_entry_enabled_at,old_gate.enabled_at)
WHERE l.deleted=0 AND (l.hx_entry_enabled_at IS NOT NULL OR old_gate.enabled_at IS NOT NULL);
