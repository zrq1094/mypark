-- Only a dedicated vehicle passage sensor may be commissioned here.
ALTER TABLE park_camera_lane_control
    ADD COLUMN qy_pass_input TINYINT NULL,
    ADD COLUMN qy_pass_level TINYINT NULL;

UPDATE park_device_brand SET adapter_status='READY' WHERE code='QY';
UPDATE park_device_protocol SET adapter_status='READY' WHERE brand_code='QY' AND version='4.23';
INSERT INTO park_device_capability(protocol_id,code)
SELECT p.id,c.code FROM park_device_protocol p CROSS JOIN (
    SELECT 'OPEN_GATE' AS code UNION ALL SELECT 'CLOSE_GATE' UNION ALL SELECT 'CAPTURE'
    UNION ALL SELECT 'PASSAGE_CONFIRMED' UNION ALL SELECT 'LED_DISPLAY' UNION ALL SELECT 'VOICE'
) c WHERE p.brand_code='QY' AND p.version='4.23';
