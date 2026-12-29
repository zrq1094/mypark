CREATE TABLE park_image (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    storage_key VARCHAR(64) NOT NULL,
    media_type VARCHAR(32) NOT NULL,
    byte_count BIGINT NOT NULL,
    width_px INT NOT NULL,
    height_px INT NOT NULL,
    uploader_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uq_park_image_storage (storage_key),
    KEY idx_park_image_scope (tenant_id,project_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO system_menu
(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500134,'上传车辆图片','parking:image:write',3,1,1500052,'','','','',0,b'1',b'1',b'1');
INSERT INTO system_role_menu (role_id,menu_id,tenant_id)
VALUES (1500001,1500134,1),(1500002,1500134,1);
