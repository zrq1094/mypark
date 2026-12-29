CREATE INDEX idx_month_renewal_time ON park_month_renewal(tenant_id,project_id,created_at,id);

INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES
(1500047,'月租车续费记录','parking:monthly-renewal:query',2,7,1500040,'monthly-renewals','ep:document','parking/monthlyRenewal/index','ParkingMonthlyRenewal',0,1,1,1),
(1500181,'导出月租车续费记录','parking:monthly-renewal:export',3,1,1500047,'','','','',0,1,1,1);
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT r.role_id,m.id,r.tenant_id FROM system_role_menu r JOIN system_menu m
 ON (r.menu_id=1500042 AND m.id=1500047) OR (r.menu_id=1500130 AND m.id=1500181)
WHERE r.deleted=0;
UPDATE system_tenant_package SET menu_ids=JSON_MERGE_PRESERVE(menu_ids,JSON_ARRAY(1500047,1500181))
 WHERE id=1500001 AND deleted=0;
