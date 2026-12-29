CREATE TABLE park_month_rate (
 tenant_id BIGINT NOT NULL,
 project_id BIGINT NOT NULL,
 vehicle_type_id BIGINT NOT NULL,
 month_cents BIGINT NULL,
 quarter_cents BIGINT NULL,
 half_year_cents BIGINT NULL,
 year_cents BIGINT NULL,
 PRIMARY KEY (tenant_id,project_id,vehicle_type_id),
 KEY idx_month_rate_type (tenant_id,vehicle_type_id)
);
ALTER TABLE park_month_card ADD package_months SMALLINT NULL;

INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES
(1500046,'月租车收费规则','parking:monthly-rate:query',2,6,1500040,'monthly-rates','ep:price-tag','parking/monthlyRate/index','ParkingMonthlyRate',0,1,1,1),
(1500180,'设置套餐价格','parking:monthly-rate:write',3,1,1500046,'','','','',0,1,1,1);
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT r.role_id,m.id,r.tenant_id FROM system_role_menu r JOIN system_menu m
 ON (r.menu_id=1500042 AND m.id=1500046) OR (r.menu_id=1500161 AND m.id=1500180)
WHERE r.deleted=0;
UPDATE system_tenant_package SET menu_ids=JSON_MERGE_PRESERVE(menu_ids,JSON_ARRAY(1500046,1500180))
 WHERE id=1500001 AND deleted=0;
