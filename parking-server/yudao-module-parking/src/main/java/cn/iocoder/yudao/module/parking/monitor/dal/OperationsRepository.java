package cn.iocoder.yudao.module.parking.monitor.dal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class OperationsRepository {
    private final JdbcClient jdbc;

    public OperationsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<DailyMetric> daily(long tenant, String ranges) {
        return jdbc.sql("""
                SELECT j.projectId,j.businessDate,
                  (SELECT COALESCE(SUM(amount_cents),0) FROM park_payment x
                    WHERE x.tenant_id=:tenant AND x.project_id=j.projectId AND x.status='SUCCESS' AND x.simulated=0
                      AND x.paid_at>=j.fromAt AND x.paid_at<j.toAt) AS real_cents,
                  (SELECT COALESCE(SUM(amount_cents),0) FROM park_payment x
                    WHERE x.tenant_id=:tenant AND x.project_id=j.projectId AND x.status='SUCCESS' AND x.simulated=1
                      AND x.paid_at>=j.fromAt AND x.paid_at<j.toAt) AS mock_cents,
                  (SELECT COALESCE(SUM(original_cents-discount_cents),0) FROM park_order x
                    WHERE x.tenant_id=:tenant AND x.project_id=j.projectId
                      AND x.status<>'CANCELLED' AND x.created_at>=j.fromAt AND x.created_at<j.toAt) AS receivable_cents,
                  (SELECT COUNT(*) FROM park_pass_record x
                    WHERE x.tenant_id=:tenant AND x.project_id=j.projectId AND x.decision='VEHICLE_ENTERED'
                      AND x.occurred_at>=j.fromAt AND x.occurred_at<j.toAt) AS entries,
                  (SELECT COUNT(*) FROM park_pass_record x
                    WHERE x.tenant_id=:tenant AND x.project_id=j.projectId AND x.decision='VEHICLE_EXITED'
                      AND x.occurred_at>=j.fromAt AND x.occurred_at<j.toAt) AS exits
                 FROM JSON_TABLE(:ranges, '$[*]' COLUMNS (
                   projectId BIGINT PATH '$.projectId',businessDate VARCHAR(10) PATH '$.date',
                   fromAt DATETIME PATH '$.from',toAt DATETIME PATH '$.to')
                 ) AS j
                 ORDER BY j.businessDate,j.projectId
                """).param("ranges", ranges).param("tenant", tenant).query(DailyMetric.class).list();
    }

    public List<LiveMetric> live(long tenant, List<Long> ids) {
        return jdbc.sql("""
                SELECT p.id AS project_id,
                  (SELECT COUNT(*) FROM park_session x WHERE x.tenant_id=:tenant AND x.project_id=p.id
                     AND x.entry_at IS NOT NULL AND x.status IN ('IN_PARK','PENDING_EXIT')) AS present,
                  (SELECT COUNT(DISTINCT plate_no) FROM park_month_access x WHERE x.tenant_id=:tenant AND x.project_id=p.id
                     AND x.enabled=1 AND x.starts_at<=UTC_TIMESTAMP(3) AND x.ends_at>UTC_TIMESTAMP(3)) AS monthly,
                  (SELECT COUNT(*) FROM park_device x WHERE x.tenant_id=:tenant AND x.project_id=p.id
                     AND x.enabled=1 AND x.deleted=0 AND x.online=1) AS online,
                  (SELECT COUNT(*) FROM park_device x WHERE x.tenant_id=:tenant AND x.project_id=p.id
                     AND x.enabled=1 AND x.deleted=0 AND x.online=0) AS offline,
                  (SELECT COUNT(*) FROM park_exception x WHERE x.tenant_id=:tenant AND x.project_id=p.id
                     AND x.status='OPEN') AS exceptions,
                  (SELECT COUNT(*) FROM park_order x WHERE x.tenant_id=:tenant AND x.project_id=p.id
                     AND x.status='UNPAID') AS unpaid
                  FROM park_project p WHERE p.tenant_id=:tenant AND p.id IN (:projects) AND p.deleted=0
                """).param("tenant", tenant).param("projects", ids).query(LiveMetric.class).list();
    }

    public List<Map<String, Object>> passage(long tenant, List<Long> ids) {
        return jdbc.sql("""
                SELECT a.project_id AS projectId,a.lane_id AS laneId,a.plate_no AS plateNo,a.direction,
                       a.decision,a.occurred_at AS occurredAt,p.name AS projectName
                  FROM park_pass_record a JOIN park_project p ON p.tenant_id=a.tenant_id AND p.id=a.project_id
                 WHERE a.tenant_id=:tenant AND a.project_id IN (:projects)
                   AND a.decision IN ('VEHICLE_ENTERED','VEHICLE_EXITED')
                 ORDER BY a.occurred_at DESC,a.id DESC LIMIT 12
                """).param("tenant", tenant).param("projects", ids).query().listOfRows();
    }

    public List<Map<String, Object>> alarms(long tenant, List<Long> ids) {
        return jdbc.sql("""
                SELECT a.project_id AS projectId,d.name AS deviceName,a.detail,a.occurred_at AS occurredAt
                  FROM park_device_alarm a JOIN park_device d ON d.id=a.device_id AND d.tenant_id=a.tenant_id
                 WHERE a.tenant_id=:tenant AND a.project_id IN (:projects)
                 ORDER BY a.occurred_at DESC,a.id DESC LIMIT 10
                """).param("tenant", tenant).param("projects", ids).query().listOfRows();
    }

    public void popupTimeout(long tenant, long project, long passage) {
        jdbc.sql("""
                UPDATE park_pass_record p JOIN park_lane l ON l.id=p.lane_id AND l.project_id=p.project_id
                  AND l.tenant_id=p.tenant_id AND l.deleted=0
                SET p.popup_timeout_at=UTC_TIMESTAMP(3)
                WHERE p.tenant_id=? AND p.project_id=? AND p.id=? AND p.historical=0
                  AND p.entry_deadline IS NULL AND p.decision IN ('MANUAL_REQUIRED','PAYMENT_REQUIRED') AND p.popup_timeout_at IS NULL
                  AND l.popup_seconds>0 AND TIMESTAMPDIFF(MICROSECOND,p.occurred_at,UTC_TIMESTAMP(3)) >=
                    IF(p.decision='MANUAL_REQUIRED',LEAST(l.popup_seconds,25),l.popup_seconds)*1000000
                """).params(tenant, project, passage).update();
    }

    public List<Map<String, Object>> workbench(long tenant, long project, boolean showVideo) {
        return jdbc.sql("""
                SELECT l.id AS laneId,l.name,l.direction,d.id AS deviceId,d.brand,d.online,
                       CASE WHEN :showVideo AND d.brand IN ('QY','VZ') THEN (
                           SELECT f.command_id FROM park_device_command f
                           WHERE f.tenant_id=:tenant AND f.project_id=:project AND f.device_id=d.id AND f.lane_id=l.id
                             AND f.event_id=v.event_id AND v.device_id=d.id AND v.image_id IS NULL AND v.oss_full_path IS NULL
                             AND (f.event_id LIKE 'desk-%' OR f.event_id LIKE 'manual-%')
                             AND f.operator_id=:operator AND f.command_type IN ('QY_OPEN','VZ_OPEN') AND f.simulated=0
                             AND f.status='EXECUTED' AND f.capture_image_id IS NULL
                             AND f.replied_at BETWEEN DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 8 SECOND) AND UTC_TIMESTAMP(3)
                           ORDER BY f.id DESC LIMIT 1
                       ) END AS frameCommandId,
                       CASE WHEN :showVideo THEN NULLIF(d.webrtc_url,'') END AS webrtcUrl,
                       v.id AS passageId,COALESCE(TIMESTAMPDIFF(SECOND,v.occurred_at,v.entry_deadline),l.popup_seconds) AS popupSeconds,v.record_timeout_entry AS recordTimeoutEntry,v.popup_timeout_at AS popupTimeoutAt,
                       TIMESTAMPDIFF(MICROSECOND,v.occurred_at,UTC_TIMESTAMP(3)) DIV 1000 AS recognitionAgeMs,
                       v.decision='MANUAL_REQUIRED' AND (v.entry_deadline IS NULL OR v.entry_deadline>UTC_TIMESTAMP(3)) AND v.popup_timeout_at IS NULL AND v.event_type='PLATE_RECOGNITION'
                         AND v.direction=l.direction AND v.device_id=d.id AND v.occurred_at BETWEEN DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 25 SECOND)
                         AND UTC_TIMESTAMP(3) AS approvalPending,
                       v.decision='PAYMENT_REQUIRED' AND s.status='PENDING_EXIT'
                         AND s.last_event_id=v.event_id AND s.exit_device_id=d.id AND s.exit_lane_id=l.id
                         AND v.device_id=d.id AND v.direction='EXIT' AND l.direction='EXIT'
                         AND o.status='UNPAID' AND o.due_cents>=0 AS chargePending,
                       JSON_UNQUOTE(JSON_EXTRACT(msg.normalized_payload,'$.data.plateColor')) AS plateColor,
                       v.plate_no AS plateNo,v.vehicle_type AS vehicleType,v.decision,v.occurred_at AS recognizedAt,v.image_id AS imageId,v.plate_image_id AS plateImageId,
                       IF(v.oss_full_path IS NOT NULL,v.id,NULL) AS ossFullId,
                       IF(v.oss_plate_path IS NOT NULL,v.id,NULL) AS ossPlateId,
                       os.id AS ossServiceId,os.updated_at AS ossUpdatedAt,
                       COALESCE(v.inner_entry_at,s.entry_at) AS entryAt,s.exit_at AS exitAt,
                       TIMESTAMPDIFF(SECOND,COALESCE(v.inner_entry_at,s.entry_at),COALESCE(s.exit_at,IF(v.decision='PAYMENT_REQUIRED',o.calculated_at,NULL),UTC_TIMESTAMP(3))) AS elapsedSeconds,
                       o.id AS orderId,o.status AS orderStatus,o.due_cents AS dueCents,
                       o.discount_cents AS discountCents,o.paid_cents AS paidCents,
                       c.status AS commandStatus,c.simulated
                 FROM park_lane l
                 LEFT JOIN park_oss_service os ON os.id=l.oss_service_id AND os.tenant_id=l.tenant_id AND os.enabled=1
                 LEFT JOIN park_device d ON d.id=(
                     SELECT d2.id FROM park_device d2 WHERE d2.tenant_id=:tenant AND d2.project_id=:project
                       AND d2.lane_id=l.id AND d2.enabled=1 AND d2.deleted=0
                     AND d2.position='PRIMARY' ORDER BY d2.id LIMIT 1)
                 LEFT JOIN park_pass_record v ON v.id=(
                     SELECT v2.id FROM park_pass_record v2 WHERE v2.tenant_id=:tenant AND v2.project_id=:project
                       AND v2.lane_id=l.id AND v2.historical=0 ORDER BY v2.id DESC LIMIT 1)
                 LEFT JOIN park_device_message msg ON msg.device_id=v.device_id AND msg.event_id=v.event_id
                    AND msg.tenant_id=:tenant AND msg.project_id=:project
                 LEFT JOIN park_session s ON s.id=v.session_id AND s.tenant_id=:tenant AND s.project_id=:project
                 LEFT JOIN park_order o ON o.session_id=s.id AND o.tenant_id=:tenant AND o.project_id=:project
                 LEFT JOIN park_device_command c ON c.id=(
                     SELECT c2.id FROM park_device_command c2 WHERE c2.tenant_id=:tenant AND c2.project_id=:project
                       AND c2.lane_id=l.id AND c2.command_type='OPEN_GATE' ORDER BY c2.id DESC LIMIT 1)
                 WHERE l.tenant_id=:tenant AND l.project_id=:project AND l.enabled=1 AND l.deleted=0
                 ORDER BY l.direction,l.id
                """).param("operator",cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId()).param("showVideo", showVideo).param("tenant", tenant).param("project", project).query().listOfRows();
    }

    public boolean laneExists(long tenant, long project, long lane) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM park_lane WHERE tenant_id=:tenant AND project_id=:project AND id=:lane AND deleted=0)")
                .param("tenant", tenant).param("project", project).param("lane", lane).query(Boolean.class).single();
    }

    public record DailyMetric(long projectId, String businessDate, long realCents, long mockCents,
                              long receivableCents, long entries, long exits) {}

    public record LiveMetric(long projectId, long present, long monthly, long online, long offline, long exceptions, long unpaid) {}
}
