CREATE TABLE park_lane_gate_rule (
 tenant_id BIGINT NOT NULL,
 project_id BIGINT NOT NULL,
 lane_id BIGINT NOT NULL,
 vehicle_type_id BIGINT NOT NULL,
 gate_mode VARCHAR(12) NOT NULL,
 operator_id BIGINT NOT NULL,
 updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY (tenant_id, project_id, lane_id, vehicle_type_id),
 INDEX idx_gate_type (tenant_id, vehicle_type_id),
 CONSTRAINT chk_lane_gate_mode CHECK (gate_mode IN ('DENY','MANUAL','AUTO'))
);
INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500170,'开闸设置','parking:lane:gate-config',3,4,1500013,'','','','',0,1,1,1);
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT a.role_id,1500170,a.tenant_id FROM system_role_menu a
JOIN system_role_menu b ON b.role_id=a.role_id AND b.tenant_id=a.tenant_id AND b.menu_id=1500121 AND b.deleted=0
WHERE a.menu_id=1500105 AND a.deleted=0;
