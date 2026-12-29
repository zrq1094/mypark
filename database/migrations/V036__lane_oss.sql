CREATE TABLE park_oss_service (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  name VARCHAR(80) NOT NULL,
  bucket VARCHAR(63) NOT NULL,
  region VARCHAR(48) NOT NULL,
  prefix VARCHAR(255) NOT NULL DEFAULT '',
  credentials VARBINARY(1024) NOT NULL,
  enabled TINYINT(1) NOT NULL DEFAULT 1,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uq_oss_name (tenant_id,name),
  UNIQUE KEY uq_oss_tenant (tenant_id,id)
) ENGINE=InnoDB;

ALTER TABLE park_lane ADD COLUMN oss_service_id BIGINT NULL,
  ADD CONSTRAINT fk_lane_oss FOREIGN KEY (tenant_id,oss_service_id)
  REFERENCES park_oss_service(tenant_id,id);

ALTER TABLE park_pass_record ADD COLUMN oss_full_path VARCHAR(1024),
  ADD COLUMN oss_plate_path VARCHAR(1024);

UPDATE park_pass_record p
JOIN park_device_message m ON m.tenant_id=p.tenant_id AND m.project_id=p.project_id
  AND m.device_id=p.device_id AND m.event_id=p.event_id
SET p.oss_full_path=NULLIF(JSON_UNQUOTE(JSON_EXTRACT(m.raw_payload,'$.content.fullPicPath')),''),
    p.oss_plate_path=NULLIF(JSON_UNQUOTE(JSON_EXTRACT(m.raw_payload,'$.content.platePicPath')),'')
WHERE JSON_EXTRACT(m.normalized_payload,'$.data.externalPictures')=true
  AND COALESCE(CHAR_LENGTH(JSON_UNQUOTE(JSON_EXTRACT(m.raw_payload,'$.content.fullPicPath'))),0)<=1024
  AND COALESCE(CHAR_LENGTH(JSON_UNQUOTE(JSON_EXTRACT(m.raw_payload,'$.content.platePicPath'))),0)<=1024;

INSERT INTO system_menu
(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500220,'OSS 服务配置','parking:oss:manage',2,3,1500140,'oss-config','ep:files','parking/ossConfig/index','ParkingOssConfig',0,1,0,1);
