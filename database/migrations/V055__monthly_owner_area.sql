ALTER TABLE park_month_card ADD owner_no CHAR(8), ADD area_ids TEXT, ADD plate_notes TEXT;
UPDATE park_month_card c JOIN (
 SELECT id, MOD(ROW_NUMBER() OVER (ORDER BY RAND()) * 7919 + FLOOR(90000000 * FIRST_VALUE(RAND()) OVER (ORDER BY id)),90000000)+10000000 AS num FROM park_month_card
) n ON n.id=c.id SET c.owner_no=n.num;
ALTER TABLE park_month_card MODIFY owner_no CHAR(8) NOT NULL, ADD UNIQUE KEY uk_month_owner(tenant_id,project_id,owner_no);
