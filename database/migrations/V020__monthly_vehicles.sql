UPDATE system_menu SET parent_id=1500042 WHERE id=1500130 AND parent_id=1500041;
UPDATE system_menu SET deleted=1,visible=0,status=1 WHERE id=1500041;
UPDATE system_role_menu SET deleted=1 WHERE menu_id=1500041 AND deleted=0;
UPDATE system_tenant_package SET menu_ids=REPLACE(REPLACE(REPLACE(menu_ids,'1500041,',''),', 1500041]',']'),',1500041]',']')
 WHERE id=1500001 AND deleted=0;

ALTER TABLE park_month_card
 MODIFY plate_no VARCHAR(510) NOT NULL,
 ADD vehicle_type_id BIGINT NULL,
 ADD space_no VARCHAR(64) NOT NULL DEFAULT '',
 ADD space_name VARCHAR(100) NOT NULL DEFAULT '',
 ADD space_count INT NOT NULL DEFAULT 1,
 ADD owner_name VARCHAR(64) NOT NULL DEFAULT '',
 ADD mobile VARCHAR(24) NOT NULL DEFAULT '',
 ADD address VARCHAR(255) NOT NULL DEFAULT '',
 ADD due_cents BIGINT NOT NULL DEFAULT 0,
 ADD paid_cents BIGINT NOT NULL DEFAULT 0,
 ADD remark VARCHAR(240) NOT NULL DEFAULT '',
 ADD deleted TINYINT NOT NULL DEFAULT 0,
 ADD INDEX idx_card_type(tenant_id,vehicle_type_id,deleted);

UPDATE park_month_card c LEFT JOIN park_vehicle v
 ON v.tenant_id=c.tenant_id AND v.project_id=c.project_id AND v.plate_no=c.plate_no AND v.vehicle_type='MONTHLY'
 SET c.vehicle_type_id=COALESCE(v.vehicle_type_id,
 (SELECT MIN(t.id) FROM park_vehicle_type t WHERE t.tenant_id=c.tenant_id AND t.category='MONTHLY' AND t.deleted=0)),
 c.remark=COALESCE(v.remark,'');

CREATE TABLE park_month_plate (
 tenant_id BIGINT NOT NULL, project_id BIGINT NOT NULL, card_id BIGINT NOT NULL,
 plate_no VARCHAR(24) NOT NULL,
 PRIMARY KEY (tenant_id,project_id,plate_no,card_id),
 KEY idx_plates_card(tenant_id,project_id,card_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
INSERT INTO park_month_plate(tenant_id,project_id,card_id,plate_no)
 SELECT tenant_id,project_id,id,plate_no FROM park_month_card;

CREATE SQL SECURITY INVOKER VIEW park_month_access AS
 SELECT c.id,c.tenant_id,c.project_id,p.plate_no,c.starts_at,c.ends_at,c.enabled,c.vehicle_type_id
 FROM park_month_card c JOIN park_month_plate p
 ON p.tenant_id=c.tenant_id AND p.project_id=c.project_id AND p.card_id=c.id
 WHERE c.deleted=0;
