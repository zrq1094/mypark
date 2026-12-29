ALTER TABLE system_tenant ADD address VARCHAR(255) NOT NULL DEFAULT '' AFTER contact_mobile;

UPDATE system_menu SET type=1,always_show=1 WHERE id=181 AND deleted=0;
UPDATE system_menu SET name=REPLACE(name,'租户','项目')
 WHERE id IN (181,129,130,131,132,133,134,920) AND deleted=0;
UPDATE system_menu SET deleted=1,visible=0,status=1
 WHERE (id=182 OR parent_id=182) AND deleted=0;
UPDATE system_role_menu SET deleted=1 WHERE menu_id IN (182,183,184,185,186) AND deleted=0;
UPDATE system_role SET name='项目管理员' WHERE code='tenant_admin' AND name='租户管理员' AND deleted=0;

-- Internal permission ceiling for newly registered projects. No login is created.
INSERT INTO system_tenant_package(id,name,status,menu_ids)
SELECT 1500001,'停车项目基础权限',0,COALESCE(JSON_ARRAYAGG(m.id), JSON_ARRAY())
FROM system_menu m JOIN system_role_menu rm ON m.id=rm.menu_id
WHERE rm.role_id=1500001 AND rm.tenant_id=1 AND rm.deleted=0 AND m.deleted=0
  AND m.id BETWEEN 1500000 AND 1500999 AND m.id NOT IN (1500022,1500023,1500120,1500121,1500140);
