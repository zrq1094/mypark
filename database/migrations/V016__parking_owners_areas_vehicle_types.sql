ALTER TABLE park_project ADD owner_project_id BIGINT NULL,
 ADD INDEX idx_park_owner (owner_project_id,deleted);
UPDATE park_project SET owner_project_id=tenant_id;
ALTER TABLE park_area ADD capacity INT UNSIGNED NOT NULL DEFAULT 0,
 ADD area_kind VARCHAR(8) NOT NULL DEFAULT 'OUTER',
 ADD CONSTRAINT chk_area_kind CHECK (area_kind IN ('INNER','OUTER'));

CREATE TABLE park_vehicle_type (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 name VARCHAR(64) NOT NULL,
 category VARCHAR(16) NOT NULL,
 type_code INT NOT NULL,
 online_sale TINYINT(1) NOT NULL DEFAULT 0,
 display_name VARCHAR(32) NOT NULL DEFAULT '',
 deleted BIT NOT NULL DEFAULT 0,
 active_key TINYINT GENERATED ALWAYS AS (IF(deleted=0,1,NULL)) VIRTUAL,
 UNIQUE KEY uq_vehicle_type_name(tenant_id,name,active_key)
);
ALTER TABLE park_vehicle ADD vehicle_type_id BIGINT NULL,
 ADD INDEX idx_vehicle_type (tenant_id,vehicle_type_id);
INSERT INTO park_vehicle_type(tenant_id,name,category,type_code)
SELECT t.id,c.name,c.category,c.code FROM system_tenant t CROSS JOIN (
 SELECT '临时车' name,'TEMPORARY' category,3651 code UNION ALL
 SELECT '月租车','MONTHLY',3652 UNION ALL SELECT '免费车','FREE',3656 UNION ALL
 SELECT '储值车','STORED',3657 UNION ALL SELECT '访客车','VISITOR',3658 UNION ALL
 SELECT '超时收费','OVERTIME',3660
) c WHERE t.deleted=0;

INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES
(1500045,'车辆类型','parking:vehicle-type:query',2,5,1500040,'types','ep:collection-tag','parking/vehicleType/index','ParkingVehicleType',0,1,1,1),
(1500160,'新增','parking:vehicle-type:create',3,1,1500045,'','','','',0,1,1,1),
(1500161,'编辑','parking:vehicle-type:update',3,2,1500045,'','','','',0,1,1,1),
(1500162,'删除','parking:vehicle-type:delete',3,3,1500045,'','','','',0,1,1,1);
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT r.role_id,m.id,r.tenant_id FROM system_role_menu r JOIN system_menu m
 ON (r.menu_id=1500041 AND m.id=1500045) OR (r.menu_id=1500130 AND m.id IN (1500160,1500161,1500162))
WHERE r.deleted=0;
UPDATE system_tenant_package SET menu_ids=JSON_MERGE_PRESERVE(menu_ids,JSON_ARRAY(1500045,1500160,1500161,1500162))
 WHERE id=1500001 AND deleted=0;
