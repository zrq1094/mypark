ALTER TABLE park_device ADD COLUMN last_seen DATETIME(3) NULL, ADD KEY idx_park_device_last_seen (online, last_seen);

CREATE TABLE park_device_brand (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(24) NOT NULL,
    name VARCHAR(60) NOT NULL,
    adapter_status VARCHAR(20) NOT NULL,
    UNIQUE KEY uq_park_brand (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO park_device_brand (code, name, adapter_status) VALUES
('VZ','臻识','PENDING'),('HX','华夏','PENDING'),('SFM','SFM','PENDING'),
('GENERIC','通用 MQTT','READY'),('SIMULATOR','虚拟相机','SIMULATED');

CREATE TABLE park_device_protocol (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    brand_code VARCHAR(24) NOT NULL,
    version VARCHAR(32) NOT NULL,
    model VARCHAR(64) NOT NULL DEFAULT '',
    firmware VARCHAR(64) NOT NULL DEFAULT '',
    adapter_status VARCHAR(20) NOT NULL,
    UNIQUE KEY uq_park_protocol (brand_code, version, model, firmware)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE park_device_capability (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    protocol_id BIGINT NOT NULL,
    code VARCHAR(40) NOT NULL,
    UNIQUE KEY uq_park_protocol_capability (protocol_id, code),
    FOREIGN KEY (protocol_id) REFERENCES park_device_protocol (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE park_device_mqtt_config (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    username VARCHAR(64) NOT NULL,
    credential_reference VARCHAR(128) NULL,
    UNIQUE KEY uq_park_mqtt_device (device_id),
    UNIQUE KEY uq_park_mqtt_identity (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE park_device_online_log (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    online BOOLEAN NOT NULL,
    reason VARCHAR(40) NOT NULL,
    occurred_at DATETIME(3) NOT NULL,
    KEY idx_park_presence (tenant_id, project_id, device_id, occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE park_device_message (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    event_id VARCHAR(100) NULL,
    direction VARCHAR(4) NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    topic VARCHAR(180) NOT NULL,
    qos TINYINT NOT NULL,
    plate_no VARCHAR(24) NULL,
    raw_payload JSON NULL,
    normalized_payload JSON NULL,
    result VARCHAR(24) NOT NULL,
    recorded_at DATETIME(3) NOT NULL,
    UNIQUE KEY uq_park_mqtt_inbound (device_id, event_id),
    KEY idx_park_mqtt_recent (tenant_id, project_id, device_id, recorded_at),
    KEY idx_park_mqtt_plate (tenant_id, project_id, plate_no, recorded_at),
    KEY idx_park_mqtt_retention (recorded_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE park_device_command (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    command_id VARCHAR(64) NOT NULL,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    lane_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    event_id VARCHAR(100) NULL,
    operator_id BIGINT NULL,
    command_type VARCHAR(40) NOT NULL,
    reason VARCHAR(120) NOT NULL,
    plate_no VARCHAR(24) NULL,
    payload JSON NOT NULL,
    status VARCHAR(24) NOT NULL,
    result VARCHAR(120) NULL,
    simulated BOOLEAN NOT NULL,
    created_at DATETIME(3) NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    attempted_at DATETIME(3) NULL,
    published_at DATETIME(3) NULL,
    replied_at DATETIME(3) NULL,
    UNIQUE KEY uq_park_cmd (command_id),
    KEY idx_park_cmd_ready (status, attempted_at, expires_at),
    KEY idx_park_cmd_history (tenant_id, project_id, device_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE park_device_alarm (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    event_id VARCHAR(100) NOT NULL,
    detail VARCHAR(240) NOT NULL,
    occurred_at DATETIME(3) NOT NULL,
    UNIQUE KEY uq_park_alarm_event (device_id, event_id),
    KEY idx_park_alarm (tenant_id, project_id, occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE park_gate_log (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    lane_id BIGINT NOT NULL,
    command_id VARCHAR(64) NOT NULL,
    operator_id BIGINT NULL,
    reason VARCHAR(120) NOT NULL,
    simulated BOOLEAN NOT NULL,
    result VARCHAR(24) NOT NULL,
    operated_at DATETIME(3) NOT NULL,
    UNIQUE KEY uq_park_gate_cmd (command_id),
    KEY idx_park_gate_project (tenant_id, project_id, operated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE park_device_sync_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    task_type VARCHAR(40) NOT NULL,
    status VARCHAR(24) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE park_event_outbox (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    event_id VARCHAR(100) NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    payload JSON NOT NULL,
    available_at DATETIME(3) NOT NULL,
    processed_at DATETIME(3) NULL,
    UNIQUE KEY uq_park_outbox_event (tenant_id, event_id),
    KEY idx_park_outbox_pending (processed_at, available_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO system_menu
(id, name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show) VALUES
(1500022, 'MQTT调试中心', 'parking:device:debug', 2, 3, 1500020, 'mqtt', 'ep:connection', 'parking/mqtt/index', 'ParkingMqtt', 0, b'1', b'1', b'1'),
(1500120, '虚拟设备调试指令', 'parking:device:debug-send', 3, 1, 1500022, '', '', '', '', 0, b'1', b'1', b'1'),
(1500121, '远程开闸', 'parking:gate:open', 3, 2, 1500022, '', '', '', '', 0, b'1', b'1', b'1');

INSERT INTO system_role_menu (role_id, menu_id, tenant_id) VALUES
(1500001,1500022,1),(1500001,1500120,1),(1500001,1500121,1),
(1500002,1500022,1),(1500002,1500121,1),
(1500005,1500022,1),(1500005,1500120,1);
