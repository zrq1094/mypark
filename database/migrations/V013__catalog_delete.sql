INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES
(1500150,'删除','parking:project:delete',3,3,1500011,'','','','',0,1,1,1),
(1500151,'删除','parking:area:delete',3,3,1500012,'','','','',0,1,1,1),
(1500152,'删除','parking:lane:delete',3,3,1500013,'','','','',0,1,1,1),
(1500153,'删除','parking:device:delete',3,3,1500021,'','','','',0,1,1,1);

-- Limit initial grants to the built-in roles already allowed to register each resource.
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT role_id,1500150+(menu_id-1500100) DIV 2,tenant_id FROM system_role_menu
WHERE deleted=0 AND role_id IN (1500001,1500002,1500005)
  AND menu_id IN (1500100,1500102,1500104,1500106);

-- NULL permits multiple archived rows without changing their original identifiers.
ALTER TABLE park_project ADD active_key TINYINT GENERATED ALWAYS AS (IF(deleted=0,1,NULL)) VIRTUAL,
 DROP INDEX uq_park_project_code, ADD UNIQUE KEY uq_park_project_code(tenant_id,code,active_key);
ALTER TABLE park_area ADD active_key TINYINT GENERATED ALWAYS AS (IF(deleted=0,1,NULL)) VIRTUAL,
 DROP INDEX uq_park_area_code, ADD UNIQUE KEY uq_park_area_code(tenant_id,project_id,code,active_key);
ALTER TABLE park_lane ADD active_key TINYINT GENERATED ALWAYS AS (IF(deleted=0,1,NULL)) VIRTUAL,
 DROP INDEX uq_park_lane_code, ADD UNIQUE KEY uq_park_lane_code(tenant_id,project_id,code,active_key);
ALTER TABLE park_device ADD active_key TINYINT GENERATED ALWAYS AS (IF(deleted=0,1,NULL)) VIRTUAL,
 DROP INDEX uq_park_device_serial, ADD UNIQUE KEY uq_park_device_serial(code,active_key),
 DROP INDEX uq_park_device_client, ADD UNIQUE KEY uq_park_device_client(client_id,active_key),
 DROP INDEX uq_park_device_position, ADD UNIQUE KEY uq_park_device_position(tenant_id,lane_id,position,active_key);
