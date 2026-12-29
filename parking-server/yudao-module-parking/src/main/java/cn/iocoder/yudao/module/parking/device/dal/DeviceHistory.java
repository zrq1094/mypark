package cn.iocoder.yudao.module.parking.device.dal;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class DeviceHistory {
    private final JdbcClient jdbc;

    public DeviceHistory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public PageResult<Map<String, Object>> messages(long tenantId, long projectId, long deviceId, PageParam page,
                                                    String type, String plate) {
        String where = """
                FROM park_device_message WHERE tenant_id=:tenant AND project_id=:project AND device_id=:device
                 AND (:type IS NULL OR event_type=:type) AND (:plate IS NULL OR plate_no LIKE CONCAT('%',:plate,'%'))
                """;
        Map<String, Object> scope = filters(tenantId, projectId, deviceId, type, plate);
        long total = jdbc.sql("SELECT COUNT(*) " + where).params(scope).query(Long.class).single();
        var rows = jdbc.sql("""
                SELECT id, direction, event_type AS eventType, topic, qos, plate_no AS plateNo,
                       raw_payload AS rawPayload, normalized_payload AS normalizedPayload, result,
                       recorded_at AS recordedAt
                """ + where + " ORDER BY id DESC LIMIT :limit OFFSET :offset")
                .params(scope).param("limit", page.getPageSize())
                .param("offset", (page.getPageNo() - 1L) * page.getPageSize()).query().listOfRows();
        return new PageResult<>(rows, total);
    }

    public List<Map<String, Object>> commands(long tenantId, long projectId, long deviceId) {
        return jdbc.sql("""
                SELECT command_id AS commandId, command_type AS commandType, status, result, simulated, reason,
                       created_at AS createdAt, replied_at AS repliedAt,
                       TIMESTAMPDIFF(MICROSECOND,published_at,replied_at) DIV 1000 AS responseMillis
                  FROM park_device_command WHERE tenant_id=:tenant AND project_id=:project AND device_id=:device
                 ORDER BY id DESC LIMIT 100
                """).param("tenant", tenantId).param("project", projectId).param("device", deviceId).query().listOfRows();
    }

    public PageResult<Map<String, Object>> presence(long tenantId, long projectId, long deviceId, PageParam page) {
        String scope = " FROM park_device_online_log WHERE tenant_id=:tenant AND project_id=:project AND device_id=:device";
        Map<String, Object> params = Map.of("tenant", tenantId, "project", projectId, "device", deviceId);
        long count = jdbc.sql("SELECT COUNT(*)" + scope).params(params).query(Long.class).single();
        var rows = jdbc.sql("SELECT id,online,reason,occurred_at AS occurredAt" + scope
                        + " ORDER BY id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit", page.getPageSize()).param("offset", (page.getPageNo() - 1L) * page.getPageSize())
                .query().listOfRows();
        return new PageResult<>(rows, count);
    }

    public List<Map<String, Object>> alarms(long tenantId, long projectId, long deviceId) {
        return jdbc.sql("""
                SELECT id, detail, occurred_at AS occurredAt FROM park_device_alarm
                 WHERE tenant_id=:tenant AND project_id=:project AND device_id=:device
                 ORDER BY id DESC LIMIT 100
                """).param("tenant", tenantId).param("project", projectId).param("device", deviceId).query().listOfRows();
    }

    private Map<String, Object> filters(long tenant, long project, long device, String type, String plate) {
        Map<String, Object> filter = new java.util.HashMap<>();
        filter.put("tenant", tenant);
        filter.put("project", project);
        filter.put("device", device);
        filter.put("type", type);
        filter.put("plate", plate);
        return filter;
    }
}
