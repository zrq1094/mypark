-- A backfilled visit can have an area without a camera or a known entrance.
ALTER TABLE park_pass_record
    MODIFY device_id BIGINT NULL,
    MODIFY lane_id BIGINT NULL,
    ADD COLUMN manual_area_id BIGINT NULL,
    ADD COLUMN manual_operator_id BIGINT NULL,
    ADD COLUMN manual_remark VARCHAR(120) NULL;

INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500221,'新增入场','parking:session:create',3,2,1500051,'','','','',0,1,1,1);
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT r.role_id,1500221,r.tenant_id FROM system_role_menu r
JOIN system_role_menu g ON g.tenant_id=r.tenant_id AND g.role_id=r.role_id AND g.menu_id=1500121 AND g.deleted=0
WHERE r.menu_id=1500051 AND r.deleted=0;
UPDATE system_tenant_package SET menu_ids=JSON_MERGE_PRESERVE(menu_ids,JSON_ARRAY(1500221))
WHERE id=1500001 AND deleted=0;
