INSERT IGNORE INTO park_fee_rule (tenant_id,project_id,name)
SELECT tenant_id,id,'虚拟相机临时车计费' FROM park_project WHERE name='虚拟联调停车场' AND tenant_id=1;
INSERT IGNORE INTO park_fee_rule_version
(tenant_id,project_id,rule_id,version_number,effective_at,free_seconds,deduct_free,first_hour_cents,later_hour_cents,max_cents,grace_seconds)
SELECT tenant_id,project_id,id,1,'2020-01-01 00:00:00',0,FALSE,500,300,3000,900
FROM park_fee_rule WHERE name='虚拟相机临时车计费' AND tenant_id=1;
INSERT IGNORE INTO park_vehicle (tenant_id,project_id,plate_no,vehicle_type)
SELECT tenant_id,id,'湘A36666','FREE' FROM park_project WHERE name='虚拟联调停车场' AND tenant_id=1;
INSERT IGNORE INTO park_vehicle (tenant_id,project_id,plate_no,vehicle_type)
SELECT tenant_id,id,'湘A49999','BLACKLIST' FROM park_project WHERE name='虚拟联调停车场' AND tenant_id=1;
INSERT INTO park_month_card (tenant_id,project_id,plate_no,starts_at,ends_at)
SELECT p.tenant_id,p.id,'湘A26888','2020-01-01','2099-12-31' FROM park_project p
WHERE p.name='虚拟联调停车场' AND p.tenant_id=1 AND NOT EXISTS
(SELECT 1 FROM park_month_card v WHERE v.tenant_id=p.tenant_id AND v.project_id=p.id AND v.plate_no='湘A26888');

INSERT IGNORE INTO park_month_plate(tenant_id,project_id,card_id,plate_no)
 SELECT tenant_id,project_id,id,plate_no FROM park_month_card WHERE tenant_id=1 AND plate_no='湘A26888';
