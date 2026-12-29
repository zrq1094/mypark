UPDATE park_pass_record target
JOIN park_recognition r ON target.tenant_id=r.tenant_id AND target.project_id=r.project_id
  AND target.device_id=r.device_id AND target.lane_id=r.lane_id AND target.direction=r.direction
  AND target.event_id=CONCAT('scan-',r.id) AND target.plate_no=r.plate_no
JOIN park_pass_record src ON src.tenant_id=r.tenant_id AND src.project_id=r.project_id
  AND src.device_id=r.device_id AND src.lane_id=r.lane_id AND src.direction=r.direction AND src.event_id=r.event_id
SET target.image_id=COALESCE(target.image_id,src.image_id),
    target.plate_image_id=COALESCE(target.plate_image_id,src.plate_image_id),
    target.oss_full_path=COALESCE(target.oss_full_path,src.oss_full_path),
    target.oss_plate_path=COALESCE(target.oss_plate_path,src.oss_plate_path)
WHERE r.recognition_status='NO_PLATE' AND r.scan_owner IS NOT NULL AND target.event_id LIKE 'scan-%';
