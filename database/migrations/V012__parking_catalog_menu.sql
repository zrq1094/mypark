UPDATE system_menu SET name='车场管理' WHERE id=1500010 AND parent_id=1500000 AND deleted=0;

UPDATE system_menu SET name='设备管理',parent_id=1500010,sort=4
WHERE id=1500021 AND parent_id=1500020 AND component='parking/device/index' AND deleted=0;

INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT d.role_id,1500010,d.tenant_id FROM system_role_menu d
LEFT JOIN system_role_menu c ON c.role_id=d.role_id AND c.tenant_id=d.tenant_id
  AND c.menu_id=1500010 AND c.deleted=0
WHERE d.menu_id=1500021 AND d.deleted=0 AND c.id IS NULL;

-- Retire the original directory only if it is empty.
UPDATE system_menu dir LEFT JOIN system_menu child ON child.parent_id=dir.id AND child.deleted=0
SET dir.status=1,dir.visible=0,dir.deleted=1
WHERE dir.id=1500020 AND dir.path='equipment' AND dir.deleted=0 AND child.id IS NULL;

UPDATE system_role_menu rm JOIN system_menu dir ON dir.id=rm.menu_id
SET rm.deleted=1 WHERE dir.id=1500020 AND dir.deleted=1 AND rm.deleted=0;
