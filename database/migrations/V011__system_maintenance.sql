INSERT INTO system_menu
(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500140,'系统维护','',1,92,1,'system-maintenance','ep:tools','','SystemMaintenance',0,b'1',b'1',b'1');

UPDATE system_menu SET parent_id=1500140, sort=CASE id WHEN 1500023 THEN 1 ELSE 2 END
WHERE id IN (1500022,1500023) AND parent_id=1500020 AND deleted=0;

-- Preserve navigation for existing MQTT roles without granting any additional leaf permissions.
INSERT INTO system_role_menu (role_id,menu_id,tenant_id)
SELECT DISTINCT existing.role_id,dirs.menu_id,existing.tenant_id
FROM system_role_menu existing
CROSS JOIN (SELECT 1 AS menu_id UNION ALL SELECT 1500140) dirs
LEFT JOIN system_role_menu assigned
  ON assigned.role_id=existing.role_id AND assigned.tenant_id=existing.tenant_id
 AND assigned.menu_id=dirs.menu_id AND assigned.deleted=0
WHERE existing.menu_id IN (1500022,1500023) AND existing.deleted=0 AND assigned.id IS NULL;
