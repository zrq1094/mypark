CREATE TABLE park_wechat_settings (
  tenant_id BIGINT NOT NULL,
  project_id BIGINT NOT NULL,
  revision BIGINT NOT NULL,
  settings BLOB NOT NULL,
  updated_by BIGINT NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (tenant_id,project_id),
  UNIQUE KEY uq_wechat_settings_project(project_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO system_menu
(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500290,'微信扫码与支付','parking:wechat:manage',2,4,1500140,'wechat-config','ep:wallet','parking/wechatConfig/index','ParkingWechatConfig',0,1,0,1);
