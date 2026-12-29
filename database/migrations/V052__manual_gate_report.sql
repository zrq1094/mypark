ALTER TABLE park_device_command ADD COLUMN gate_direction VARCHAR(12) NULL;
UPDATE park_device_command c JOIN park_lane l ON l.tenant_id=c.tenant_id AND l.project_id=c.project_id AND l.id=c.lane_id
SET c.gate_direction=l.direction
WHERE c.command_type IN ('HX_OPEN','QY_OPEN','VZ_OPEN') AND c.operator_id IS NOT NULL AND c.event_id IS NULL AND c.simulated=0;

INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500093,'人工开闸记录','parking:passage:query',2,3,1500090,'manual-gate','ep:unlock','parking/manualGate/index','ParkingManualGate',0,1,1,1);
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT r.role_id,1500093,r.tenant_id FROM system_role_menu r
WHERE r.menu_id=1500092 AND r.deleted=0;
UPDATE system_tenant_package SET menu_ids=JSON_MERGE_PRESERVE(menu_ids,JSON_ARRAY(1500093))
WHERE deleted=0 AND (JSON_CONTAINS(menu_ids,'1500092') OR (id=1500001 AND JSON_CONTAINS(menu_ids,'1500090'))) AND NOT JSON_CONTAINS(menu_ids,'1500093');
