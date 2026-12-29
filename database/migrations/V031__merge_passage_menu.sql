-- Keep the hidden route available for bookmarks, including roles with only the old entry.
INSERT INTO system_role_menu (role_id,menu_id,tenant_id)
SELECT DISTINCT r.role_id,m.id,r.tenant_id
FROM system_role_menu r JOIN system_menu m ON m.id IN (1500050,1500052) AND m.deleted=0
WHERE r.menu_id=1500082 AND r.deleted=0
  AND NOT EXISTS (SELECT 1 FROM system_role_menu a WHERE a.tenant_id=r.tenant_id
                  AND a.role_id=r.role_id AND a.menu_id=m.id AND a.deleted=0);

UPDATE system_menu SET visible=0 WHERE id=1500082 AND component='parking/realtime/index' AND deleted=0;
