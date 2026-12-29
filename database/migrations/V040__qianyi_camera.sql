INSERT INTO park_device_brand(code,name,adapter_status) VALUES ('QY','芊熠','RECEIVE_ONLY');
INSERT INTO park_device_protocol(brand_code,version,adapter_status) VALUES ('QY','4.23','RECEIVE_ONLY');
INSERT INTO park_device_capability(protocol_id,code)
SELECT id,'HEARTBEAT' FROM park_device_protocol WHERE brand_code='QY' AND version='4.23'
UNION ALL
SELECT id,'PLATE_RECOGNITION' FROM park_device_protocol WHERE brand_code='QY' AND version='4.23';
