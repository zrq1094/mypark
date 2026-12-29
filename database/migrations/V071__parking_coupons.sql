ALTER TABLE park_coupon
 ADD plate_no VARCHAR(24), ADD starts_at DATETIME(3), ADD ends_at DATETIME(3),
 ADD issued_by BIGINT, ADD issued_at DATETIME(3), ADD request_id VARCHAR(40),
 ADD changed_by BIGINT, ADD changed_at DATETIME(3),
 ADD UNIQUE KEY uq_coupon_issue(tenant_id,project_id,request_id),
 ADD INDEX ix_coupon_plate(tenant_id,project_id,plate_no,status);
ALTER TABLE park_coupon_record DROP INDEX uq_park_coupon_record,
 ADD state VARCHAR(16) NOT NULL DEFAULT 'USED', ADD operator_id BIGINT, ADD finished_at DATETIME(3),
 ADD active_order BIGINT, ADD active_coupon BIGINT, ADD request_id VARCHAR(40),
 ADD UNIQUE KEY uq_coupon_use(tenant_id,project_id,request_id),
 ADD UNIQUE KEY uq_coupon_active_order(active_order),
 ADD UNIQUE KEY uq_coupon_active_ticket(active_coupon),
 ADD INDEX ix_coupon_history(tenant_id,project_id,coupon_id);
UPDATE park_coupon_record SET active_order=order_id,active_coupon=coupon_id WHERE id>0
 AND order_id IN (SELECT oid FROM (SELECT order_id oid FROM park_coupon_record GROUP BY order_id HAVING COUNT(*)=1) a)
 AND coupon_id IN (SELECT cid FROM (SELECT coupon_id cid FROM park_coupon_record GROUP BY coupon_id HAVING COUNT(*)=1) b);

CREATE TABLE park_coupon_audit (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, tenant_id BIGINT NOT NULL, project_id BIGINT NOT NULL,
 coupon_id BIGINT NOT NULL, operator_id BIGINT NOT NULL, action VARCHAR(24) NOT NULL, created_at DATETIME(3) NOT NULL,
 KEY ix_coupon_audit(tenant_id,project_id,coupon_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO system_menu(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES
(1500300,'优惠券管理','parking:coupon:query',2,9,1500000,'coupons','ep:ticket','parking/coupons/index','ParkingCoupons',0,1,0,1),
(1500301,'发券','parking:coupon:issue',3,1,1500300,'','','','',0,1,0,1),
(1500302,'停启与撤销','parking:coupon:manage',3,2,1500300,'','','','',0,1,0,1),
(1500303,'工作台用券','parking:coupon:use',3,3,1500300,'','','','',0,1,0,1);
