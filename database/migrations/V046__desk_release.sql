CREATE TABLE park_desk_release (
    passage_id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL, project_id BIGINT NOT NULL,
    session_id BIGINT NOT NULL, order_id BIGINT NOT NULL,
    operator_id BIGINT NOT NULL, method VARCHAR(12) NOT NULL,
    amount_cents BIGINT NOT NULL, command_id VARCHAR(64) NOT NULL,
    released_at DATETIME(3) NOT NULL,
    KEY idx_desk_session (tenant_id,project_id,session_id,passage_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show) VALUES
(1500222,'人工收费','parking:workbench:cash',3,11,1500081,'','','','',0,1,1,1),
(1500223,'免费放行','parking:workbench:waive',3,12,1500081,'','','','',0,1,1,1);
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT r.role_id,m.id,r.tenant_id FROM system_role_menu r
JOIN system_role_menu g ON g.tenant_id=r.tenant_id AND g.role_id=r.role_id AND g.menu_id=1500121 AND g.deleted=0
JOIN system_role_menu o ON o.tenant_id=r.tenant_id AND o.role_id=r.role_id AND o.menu_id=1500063 AND o.deleted=0
JOIN system_menu m ON m.id IN (1500222,1500223)
WHERE r.menu_id=1500081 AND r.deleted=0;
UPDATE system_tenant_package SET menu_ids=JSON_MERGE_PRESERVE(menu_ids,JSON_ARRAY(1500222,1500223))
WHERE id=1500001 AND deleted=0;
