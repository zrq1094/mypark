CREATE TABLE park_recognition (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    lane_id BIGINT NOT NULL,
    event_id VARCHAR(100) NOT NULL,
    direction VARCHAR(12) NOT NULL,
    brand VARCHAR(24) NOT NULL,
    plate_no VARCHAR(24),
    recognition_status VARCHAR(40) NOT NULL,
    historical BOOLEAN NOT NULL,
    occurred_at DATETIME(3) NOT NULL,
    received_at DATETIME(3),
    UNIQUE KEY uq_recognition_device_event(device_id,event_id),
    KEY idx_recognition_recent(tenant_id,project_id,occurred_at,id),
    KEY idx_recognition_camera(tenant_id,project_id,device_id,occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO park_recognition(tenant_id,project_id,device_id,lane_id,event_id,direction,brand,plate_no,
                             recognition_status,historical,occurred_at,received_at)
SELECT p.tenant_id,p.project_id,p.device_id,p.lane_id,p.event_id,p.direction,COALESCE(d.brand,'UNKNOWN'),p.plate_no,
       CASE WHEN p.decision='INVALID_PLATE' THEN 'INVALID_PLATE' WHEN p.plate_no IS NULL THEN 'NO_PLATE'
            ELSE 'RECOGNIZED' END,p.historical,p.occurred_at,m.recorded_at
FROM park_pass_record p
LEFT JOIN park_device d ON d.id=p.device_id AND d.tenant_id=p.tenant_id AND d.project_id=p.project_id
LEFT JOIN park_device_message m ON m.device_id=p.device_id AND m.event_id=p.event_id
    AND m.tenant_id=p.tenant_id AND m.project_id=p.project_id AND m.direction='UP'
WHERE p.event_type IN ('PLATE_RECOGNITION','HISTORY_RECORD')
  AND NOT (p.event_id LIKE 'manual-%' AND m.id IS NULL)
ORDER BY p.id;

INSERT INTO system_menu
(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show)
VALUES (1500092,'识别记录','parking:passage:query',2,2,1500090,'recognition','ep:camera','parking/recognition/index','ParkingRecognition',0,1,1,1);

INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT DISTINCT r.role_id,1500092,r.tenant_id FROM system_role_menu r
JOIN system_menu m ON m.id=r.menu_id AND m.permission='parking:passage:query' AND m.deleted=0
WHERE r.deleted=0 AND r.menu_id<>1500092;
INSERT INTO system_role_menu(role_id,menu_id,tenant_id)
SELECT r.role_id,1500090,r.tenant_id FROM system_role_menu r
WHERE r.menu_id=1500092 AND r.deleted=0 AND NOT EXISTS (
    SELECT 1 FROM system_role_menu a WHERE a.role_id=r.role_id AND a.tenant_id=r.tenant_id
      AND a.menu_id=1500090 AND a.deleted=0);
