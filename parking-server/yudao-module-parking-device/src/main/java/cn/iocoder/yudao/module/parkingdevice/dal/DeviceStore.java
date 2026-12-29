package cn.iocoder.yudao.module.parkingdevice.dal;

import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceEvent;
import cn.iocoder.yudao.module.parkingdevice.core.model.EventType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class DeviceStore {
    private static final String CONTEXT_SQL = """
            SELECT d.id,d.tenant_id,d.project_id,d.lane_id,d.code AS device_sn,d.brand,d.model,
                   d.protocol_version,d.firmware_version,l.direction,d.enabled,d.online,d.board_type,q.product_key AS qy_product,
                   (d.position='AUXILIARY') AS auxiliary,
                   (d.position='PRIMARY'
                    AND EXISTS (
                       SELECT 1 FROM park_device_command v WHERE v.device_id=d.id AND v.tenant_id=d.tenant_id
                         AND v.project_id=d.project_id AND v.simulated=0
                         AND v.status='EXECUTED' AND ((d.brand='HX' AND v.command_type='HX_VERSION'
                           AND EXISTS (SELECT 1 FROM park_device_message m
                               WHERE m.tenant_id=v.tenant_id AND m.project_id=v.project_id AND m.device_id=v.device_id
                                 AND m.event_id=v.command_id AND m.event_type='COMMAND_REPLY' AND m.result='PROCESSED'
                                 AND m.topic=CONCAT('/device/',d.code,'/update')))
                           OR (d.brand='QY' AND v.command_type='QY_VERSION' AND v.result=CONCAT('SN ',d.code))
                           OR (d.brand='VZ' AND v.command_type='VZ_VERSION' AND v.result=CONCAT('SN ',d.code)))
                   )) AS lane_control
              FROM park_device d
              LEFT JOIN park_qy_topic q ON d.brand='QY' AND q.tenant_id=d.tenant_id AND q.project_id=d.project_id
                   AND q.device_id=d.id AND q.serial=d.code
              JOIN park_lane l ON l.id=d.lane_id AND l.project_id=d.project_id AND l.tenant_id=d.tenant_id
              JOIN park_project p ON p.id=d.project_id AND p.tenant_id=d.tenant_id
              JOIN park_area a ON a.id=l.area_id AND a.project_id=d.project_id AND a.tenant_id=d.tenant_id
             WHERE d.deleted=0 AND l.deleted=0 AND p.deleted=0 AND a.deleted=0
              AND d.enabled=1 AND l.enabled=1 AND p.enabled=1 AND a.enabled=1
            """;
    private final JdbcClient jdbc;

    public DeviceStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<DeviceContext> bySerial(String serial) {
        return jdbc.sql(CONTEXT_SQL + " AND d.code=:serial")
                .param("serial", serial).query(DeviceContext.class).optional();
    }

    public Optional<DeviceContext> byId(long deviceId) {
        return jdbc.sql(CONTEXT_SQL + " AND d.id=:id")
                .param("id", deviceId).query(DeviceContext.class).optional();
    }

    public boolean inbound(DeviceEvent event, String topic, int qos, String raw, String normalized, String result) {
        return message(event.device(), event.eventId(), "UP", event.eventType().name(), topic, qos,
                event.plateNo(), raw, normalized, result);
    }

    public boolean message(DeviceContext device, String eventId, String direction, String type, String topic,
                           int qos, String plate, String raw, String normalized, String result) {
        return jdbc.sql("""
                INSERT IGNORE INTO park_device_message
                    (tenant_id,project_id,device_id,event_id,direction,event_type,topic,qos,plate_no,
                     raw_payload,normalized_payload,result,recorded_at)
                VALUES (:tenant,:project,:device,:event,:direction,:type,:topic,:qos,:plate,
                        :raw,:normalized,:result,UTC_TIMESTAMP(3))
                """).param("tenant", device.tenantId()).param("project", device.projectId())
                .param("device", device.id()).param("event", eventId).param("direction", direction)
                .param("type", type).param("topic", topic).param("qos", qos).param("plate", plate)
                .param("raw", raw).param("normalized", normalized).param("result", result).update() == 1;
    }

    public void recognition(DeviceContext device, String eventId, String plate, String status,
                            boolean historical, Instant occurredAt) {
        jdbc.sql("""
                INSERT INTO park_recognition(tenant_id,project_id,device_id,lane_id,event_id,direction,brand,
                         plate_no,recognition_status,historical,occurred_at,received_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE id=id
                """).params(device.tenantId(), device.projectId(), device.id(), device.laneId(), eventId,
                device.direction(), device.brand(), plate, status, historical,
                LocalDateTime.ofInstant(occurredAt, ZoneOffset.UTC), LocalDateTime.now(ZoneOffset.UTC)).update();
    }

    public void presence(DeviceContext device, boolean online, String reason) {
        int changed = jdbc.sql("""
                UPDATE park_device SET online=:online
                WHERE id=:device AND tenant_id=:tenant AND project_id=:project AND online<>:online
                """).param("device", device.id()).param("tenant", device.tenantId())
                .param("project", device.projectId()).param("online", online).update();
        if (changed != 0) {
            jdbc.sql("""
                    INSERT INTO park_device_online_log(tenant_id,project_id,device_id,online,reason,occurred_at)
                    VALUES (:tenant,:project,:device,:online,:reason,UTC_TIMESTAMP(3))
                    """).param("device", device.id()).param("tenant", device.tenantId())
                    .param("project", device.projectId()).param("online", online).param("reason", reason).update();
        }
    }

    public void seen(DeviceEvent event) {
        var d = event.device();
        if ("QY".equals(d.brand()) && (event.eventType()==EventType.HEARTBEAT || event.eventType()==EventType.DEVICE_ONLINE)) {
            String key = event.data().path("qyProduct").asText("");
            if (!key.equals(d.qyProduct())) {
                jdbc.sql("""
                        INSERT INTO park_qy_topic(tenant_id,project_id,device_id,serial,product_key)
                        VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE product_key=?
                        """).params(d.tenantId(),d.projectId(),d.id(),d.deviceSn(),key,key).update();
            }
        }
        jdbc.sql("""
                UPDATE park_device SET last_seen=UTC_TIMESTAMP(3),
                    last_heartbeat=IF(:heartbeat,UTC_TIMESTAMP(3),last_heartbeat),
                    last_recognition=IF(:recognition,UTC_TIMESTAMP(3),last_recognition)
                WHERE id=:id AND tenant_id=:tenant AND project_id=:project
                """).param("id", event.device().id()).param("tenant", event.device().tenantId())
                .param("project", event.device().projectId())
                .param("heartbeat", event.eventType() == EventType.HEARTBEAT)
                .param("recognition", event.eventType() == EventType.PLATE_RECOGNITION).update();
    }

    public void timeoutOffline(int offlineSeconds) {
        LocalDateTime cutoff = LocalDateTime.now(ZoneOffset.UTC).minusSeconds(offlineSeconds);
        List<Map<String, Object>> stale = jdbc.sql("""
                SELECT id, tenant_id, project_id FROM park_device
                 WHERE online=1 AND (enabled=0 OR deleted=1 OR last_seen < :cutoff)
                """).param("cutoff", cutoff).query().listOfRows();
        for (Map<String, Object> row : stale) {
            long id = ((Number) row.get("id")).longValue();
            int changed = jdbc.sql("""
                    UPDATE park_device SET online=0
                     WHERE id=:id AND online=1 AND (enabled=0 OR deleted=1 OR last_seen < :cutoff)
                    """).param("id", id).param("cutoff", cutoff).update();
            if (changed != 0) {
                jdbc.sql("""
                        INSERT INTO park_device_online_log(tenant_id,project_id,device_id,online,reason,occurred_at)
                        VALUES (:tenant,:project,:id,0,'HEARTBEAT_TIMEOUT',UTC_TIMESTAMP(3))
                        """).param("tenant", row.get("tenant_id")).param("project", row.get("project_id"))
                        .param("id", id).update();
            }
        }
    }

    public void alarm(DeviceEvent event, String detail) {
        jdbc.sql("""
                INSERT INTO park_device_alarm(tenant_id,project_id,device_id,event_id,detail,occurred_at)
                VALUES(:tenant,:project,:device,:event,:detail,UTC_TIMESTAMP(3))
                """).param("tenant", event.device().tenantId()).param("project", event.device().projectId())
                .param("device", event.device().id()).param("event", event.eventId()).param("detail", detail).update();
    }

    public void purgeLogs(Instant cutoff) {
        jdbc.sql("DELETE FROM park_device_message WHERE recorded_at < :cutoff ORDER BY recorded_at LIMIT 5000")
                .param("cutoff", LocalDateTime.ofInstant(cutoff, ZoneOffset.UTC)).update();
    }
}
