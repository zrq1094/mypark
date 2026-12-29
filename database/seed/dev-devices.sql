INSERT IGNORE INTO park_project (tenant_id, owner_project_id, code, name, capacity, timezone)
VALUES (1, 1, FLOOR(1000 + RAND()*9000), '虚拟联调停车场', 60, 'Asia/Shanghai');
INSERT IGNORE INTO park_area (tenant_id, project_id, code, name)
SELECT 1, id, 'DEMO-A', '虚拟联调区域' FROM park_project WHERE name='虚拟联调停车场' AND tenant_id=1;
INSERT IGNORE INTO park_lane (tenant_id, project_id, area_id, code, name, direction)
SELECT 1, project_id, id, '1', '虚拟入口', 'ENTRY' FROM park_area WHERE code='DEMO-A' AND tenant_id=1;
INSERT IGNORE INTO park_lane (tenant_id, project_id, area_id, code, name, direction)
SELECT 1, project_id, id, '2', '虚拟出口', 'EXIT' FROM park_area WHERE code='DEMO-A' AND tenant_id=1;
INSERT IGNORE INTO park_device
(tenant_id, project_id, lane_id, code, name, brand, model, protocol_version, position, client_id)
SELECT 1, project_id, id, 'SIM-CAM-001', '虚拟入口相机', 'SIMULATOR', 'MR-SIM', '1.0', 'PRIMARY', 'SIM-CAM-001'
FROM park_lane WHERE tenant_id=1 AND code='1';
INSERT IGNORE INTO park_device
(tenant_id, project_id, lane_id, code, name, brand, model, protocol_version, position, client_id)
SELECT 1, project_id, id, 'SIM-CAM-002', '虚拟出口相机', 'SIMULATOR', 'MR-SIM', '1.0', 'PRIMARY', 'SIM-CAM-002'
FROM park_lane WHERE tenant_id=1 AND code='2';
