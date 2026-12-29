CREATE TABLE park_platform_mqtt (
    id TINYINT PRIMARY KEY,
    encrypted_settings VARBINARY(4096) NOT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT chk_platform_mqtt_singleton CHECK (id = 1)
) ENGINE=InnoDB;

INSERT INTO system_menu
(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show) VALUES
(1500023,'MQTT 配置','parking:mqtt:manage',2,2,1500020,'mqtt-config','ep:setting','parking/mqttConfig/index','ParkingMqttConfig',0,b'1',b'0',b'1');
