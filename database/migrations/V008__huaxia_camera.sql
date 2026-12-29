UPDATE park_device_brand SET adapter_status='RECEIVE_ONLY' WHERE code='HX';
INSERT INTO park_device_protocol(brand_code,version,adapter_status) VALUES ('HX','1.21','RECEIVE_ONLY');
INSERT INTO park_device_capability(protocol_id,code)
SELECT id, 'HEARTBEAT' FROM park_device_protocol WHERE brand_code='HX' AND version='1.21'
UNION ALL
SELECT id, 'PLATE_RECOGNITION' FROM park_device_protocol WHERE brand_code='HX' AND version='1.21';
