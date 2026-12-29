CREATE TABLE park_coupon_merchant (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,tenant_id BIGINT NOT NULL,project_id BIGINT NOT NULL,
 user_id BIGINT NOT NULL,name VARCHAR(100) NOT NULL,contact_name VARCHAR(60) NOT NULL,
 phone VARCHAR(32) NOT NULL,address VARCHAR(200) NOT NULL,kind VARCHAR(20) NOT NULL,
 enabled TINYINT NOT NULL,max_cents BIGINT NOT NULL,allow_free TINYINT NOT NULL,
 issue_limit INT NOT NULL,issued_count INT NOT NULL DEFAULT 0,remark VARCHAR(300) NOT NULL,
 updated_by BIGINT NOT NULL,updated_at DATETIME(3) NOT NULL,revision INT NOT NULL DEFAULT 1,
 UNIQUE KEY uq_coupon_shop(tenant_id,project_id,name),
 UNIQUE KEY uq_coupon_shop_user(tenant_id,project_id,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
ALTER TABLE park_coupon ADD merchant_id BIGINT, ADD INDEX ix_coupon_shop(tenant_id,project_id,merchant_id);
INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500304,'商家管理','parking:merchant:manage',3,4,1500300,'','','','',0,1,0,1),
       (1500305,'商家发券','parking:merchant:issue',3,5,1500300,'','','','',0,1,0,1);
UPDATE system_tenant_package SET menu_ids=JSON_MERGE_PRESERVE(menu_ids,JSON_ARRAY(1500304,1500305))
 WHERE id=1500001 AND deleted=0 AND JSON_CONTAINS(menu_ids,'1500300') AND NOT JSON_CONTAINS(menu_ids,'1500304');
