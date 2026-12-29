INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500182,'导出进出记录','parking:passage:export',3,1,1500052,'','','','',0,1,1,1);

INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT r.role_id,1500182,r.tenant_id FROM system_role_menu r
JOIN system_role_menu e ON e.tenant_id=r.tenant_id AND e.role_id=r.role_id AND e.menu_id=1500181 AND e.deleted=0
WHERE r.menu_id=1500052 AND r.deleted=0;
UPDATE system_tenant_package SET menu_ids=JSON_MERGE_PRESERVE(menu_ids,JSON_ARRAY(1500182))
WHERE id=1500001 AND deleted=0;
