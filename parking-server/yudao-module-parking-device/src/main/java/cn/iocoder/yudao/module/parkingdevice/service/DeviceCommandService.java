package cn.iocoder.yudao.module.parkingdevice.service;

import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.core.registry.DriverRegistry;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiCommands;
import cn.iocoder.yudao.module.parkingdevice.driver.vz.VzCommands;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class DeviceCommandService {
    private static final int TTL_SECONDS = 5;
    private static final Pattern COMMAND_ID = Pattern.compile("[a-f0-9]{32}");
    private final JdbcClient jdbc;
    private final DriverRegistry registry;
    private final ObjectMapper json;
    private final boolean simulationEnabled;

    public DeviceCommandService(JdbcClient jdbc, DriverRegistry registry, ObjectMapper json,
                                @Value("${mr.environment:prod}") String environment) {
        this.jdbc = jdbc;
        this.registry = registry;
        this.json = json;
        simulationEnabled = "dev".equals(environment) || "test".equals(environment);
    }

    @Transactional(noRollbackFor = ProtocolException.class)
    public String enqueue(DeviceContext device, CommandType type, String eventId, Long operator,
                          String reason, String plate, JsonNode data) {
        if (device.auxiliary() || !simulationEnabled || !device.simulator()) {
            throw new ProtocolException("NOT_SUPPORTED");
        }
        if (!device.enabled() || !device.online()) {
            throw new ProtocolException("DEVICE_OFFLINE");
        }
        if (type != CommandType.OPEN_GATE && type != CommandType.CLOSE_GATE && type != CommandType.CAPTURE
                && type != CommandType.VOICE && type != CommandType.LED_DISPLAY) {
            throw new ProtocolException("NOT_SUPPORTED");
        }
        String commandId = UUID.randomUUID().toString().replace("-", "");
        Instant now = Instant.now();
        JsonNode payload = data == null ? json.createObjectNode() : data;
        registry.get(device).encode(device, new DeviceCommand(commandId, eventId, type, now, TTL_SECONDS, payload));
        jdbc.sql("""
                INSERT INTO park_device_command
                (command_id,tenant_id,project_id,lane_id,device_id,event_id,operator_id,command_type,reason,
                 plate_no,payload,status,simulated,created_at,expires_at)
                VALUES (:command,:tenant,:project,:lane,:device,:event,:operator,:type,:reason,
                        :plate,:data,'CREATED',1,:now,:expires)
                """).param("command", commandId).param("tenant", device.tenantId()).param("project", device.projectId())
                .param("lane", device.laneId()).param("device", device.id()).param("event", eventId)
                .param("operator", operator).param("type", type.name()).param("reason", reason)
                .param("plate", plate).param("data", payload.toString())
                .param("now", LocalDateTime.ofInstant(now, ZoneOffset.UTC))
                .param("expires", LocalDateTime.ofInstant(now.plusSeconds(TTL_SECONDS), ZoneOffset.UTC)).update();
        if (gate(type)) {
            jdbc.sql("""
                    INSERT INTO park_gate_log(tenant_id,project_id,lane_id,command_id,operator_id,reason,
                                              simulated,result,operated_at)
                    VALUES (:tenant,:project,:lane,:command,:operator,:reason,1,'CREATED',UTC_TIMESTAMP(3))
                    """).param("tenant", device.tenantId()).param("project", device.projectId()).param("lane", device.laneId())
                    .param("command", commandId).param("operator", operator).param("reason", reason).update();
        }
        return commandId;
    }

    // Operator-confirmed recognition needs a verified relay, not an automatic passage input.
    public boolean manualGateReady(DeviceContext d) {
        if (!d.enabled() || !d.online() || !d.supportedCamera()) return false;
        return jdbc.sql("""
                SELECT d.id FROM park_device d
                WHERE d.tenant_id=? AND d.project_id=? AND d.lane_id=? AND d.id=? AND d.code=? AND d.brand=?
                  AND d.position='PRIMARY' AND d.deleted=0 AND d.enabled=1 AND d.online=1
                  AND EXISTS (SELECT 1 FROM park_device_command c WHERE c.tenant_id=d.tenant_id
                    AND c.project_id=d.project_id AND c.device_id=d.id
                    AND c.simulated=0 AND c.status='EXECUTED' AND c.command_type=CONCAT(d.brand,'_VERSION')
                    AND ((d.brand<>'HX' AND c.result=CONCAT('SN ',d.code))
                         OR (d.brand='HX' AND (c.lane_id=d.lane_id OR EXISTS (
                             SELECT 1 FROM park_device_message m
                             WHERE m.tenant_id=c.tenant_id AND m.project_id=c.project_id AND m.device_id=c.device_id
                               AND m.event_id=c.command_id AND m.event_type='COMMAND_REPLY' AND m.result='PROCESSED'
                               AND m.topic=CONCAT('/device/',d.code,'/update')
                         )))))
                FOR UPDATE
                """).params(d.tenantId(),d.projectId(),d.laneId(),d.id(),d.deviceSn(),d.brand())
                .query(Long.class).optional().isPresent();
    }

    // Only the parking workflow may enqueue a real gate action. The generic debug API stays simulated.
    @Transactional
    public String enqueueLaneOpen(DeviceEvent event, String reason, Long operator) {
        var device = event.device();
        Instant now = Instant.now();
        boolean desk = operator != null && event.eventId().startsWith("desk-")
                && "WORKBENCH".equals(event.data().path("source").asText())
                && operator.equals(event.data().path("operatorId").longValue());
        if (!(desk ? manualGateReady(device) : device.liveGate()) || !device.online() || event.observationOnly() || event.historical()
                || event.eventType() != EventType.PLATE_RECOGNITION || event.plateNo() == null
                || event.occurredAt().isBefore(now.minusSeconds(25)) || event.occurredAt().isAfter(now.plusSeconds(3)))
            return null;
        var at = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        var occurred = LocalDateTime.ofInstant(event.occurredAt(), ZoneOffset.UTC);
        // Recheck the current binding under lock; never dispatch an event after a lane change.
        if (!desk && jdbc.sql("""
                SELECT l.id FROM park_lane l JOIN park_device d
                  ON d.tenant_id=l.tenant_id AND d.project_id=l.project_id AND d.lane_id=l.id
                WHERE l.tenant_id=? AND l.project_id=? AND l.id=? AND d.id=? AND d.code=?
                  AND l.direction=? AND d.brand=? AND d.position='PRIMARY'
                  AND l.enabled=1 AND d.enabled=1 AND l.deleted=0 AND d.deleted=0
                FOR UPDATE
                """).params(device.tenantId(),device.projectId(),device.laneId(),device.id(),device.deviceSn(),
                        device.direction(),device.brand())
                .query(Long.class).optional().isEmpty()) return null;
        if (!jdbc.sql("""
                SELECT id FROM park_device_command WHERE device_id=? AND tenant_id=? AND project_id=?
                  AND simulated=0 AND command_type NOT IN ('HX_LED','VZ_LED','QY_LED') AND (event_id=? OR status IN ('CREATED','PUBLISHED') OR created_at>?)
                LIMIT 1 FOR UPDATE
                """).params(device.id(),device.tenantId(),device.projectId(),event.eventId(),at.minusSeconds(1))
                .query(Long.class).list().isEmpty()) return null;
        var id = HuaxiaAction.nextId(now);
        var encoded = VzCommands.open(json,device,id,now);
        var expires = occurred.plusSeconds(25).isBefore(at.plusSeconds(TTL_SECONDS))
                ? occurred.plusSeconds(25) : at.plusSeconds(TTL_SECONDS);
        jdbc.sql("""
                INSERT INTO park_device_command(command_id,tenant_id,project_id,lane_id,device_id,event_id,
                    operator_id,command_type,reason,plate_no,payload,status,simulated,created_at,expires_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,'CREATED',0,?,?)
                """).params(id,device.tenantId(),device.projectId(),device.laneId(),device.id(),event.eventId(),
                operator,device.brand()+"_OPEN",reason,event.plateNo(),new String(encoded.payload(),java.nio.charset.StandardCharsets.UTF_8),
                at,expires).update();
        jdbc.sql("""
                INSERT INTO park_gate_log(tenant_id,project_id,lane_id,command_id,operator_id,reason,simulated,result,operated_at)
                VALUES (?,?,?,?,?,?,0,'CREATED',?)
                """).params(device.tenantId(),device.projectId(),device.laneId(),id,operator,reason,at).update();
        return id;
    }

    public boolean huaxiaReply(DeviceEvent event) {
        var device = event.device();
        if (!device.supportedCamera()) return false;
        boolean vz = "VZ".equals(device.brand());
        String id = event.eventId();
        var type = jdbc.sql("""
                SELECT command_type FROM park_device_command
                WHERE command_id=? AND tenant_id=? AND project_id=? AND device_id=? AND lane_id=?
                  AND simulated=0 AND attempted_at IS NOT NULL AND status IN ('CREATED','PUBLISHED')
                  AND expires_at>=UTC_TIMESTAMP(3)
                """).params(id, device.tenantId(), device.projectId(), device.id(), device.laneId())
                .query(String.class).optional().orElse("");
        for (var action : HuaxiaAction.values()) {
            boolean qy = "QY".equals(device.brand());
            if (qy && QianyiCommands.name(action)==null) continue;
            String expected = qy ? QianyiCommands.name(action)+"_rsp" : vz ? VzCommands.name(action) : action.response();
            if (!(device.brand()+"_"+action.name()).equals(type) || expected == null
                    || !expected.equals(event.data().path("cmd").asText())) continue;
            String status = "ok".equals(event.data().path("status").asText()) ? "EXECUTED" : "FAILED";
            if (qy && "iooutput_rsp".equals(expected) && !(action.opens() ? "on" : "off").equals(event.data().path("type").asText())) return false;
            String feedback = qy && action != HuaxiaAction.VERSION ? status : !vz && !qy ? action.feedback(event.data())
                    : action == HuaxiaAction.VERSION && "EXECUTED".equals(status) ? "SN " + device.deviceSn()
                    : "code=" + event.data().path("code").asText();
            int changed = jdbc.sql("""
                    UPDATE park_device_command SET status=?, result=?, replied_at=UTC_TIMESTAMP(3)
                    WHERE command_id=? AND tenant_id=? AND project_id=? AND device_id=? AND command_type=?
                      AND simulated=0 AND status IN ('CREATED','PUBLISHED') AND expires_at>=UTC_TIMESTAMP(3)
                    """).params(status, feedback, id, device.tenantId(), device.projectId(),
                    device.id(), type).update();
            if (changed == 1 && action.gate()) gateResult(id, status);
            return changed == 1;
        }
        return false;
    }

    public void reply(DeviceEvent event) {
        if (!simulationEnabled || !event.device().simulator()) {
            return;
        }
        String id = event.data().path("commandId").asText();
        String status = event.data().path("status").asText();
        if (!COMMAND_ID.matcher(id).matches()
                || !("ACKNOWLEDGED".equals(status) || "EXECUTED".equals(status) || "FAILED".equals(status))) {
            return;
        }
        int changed = jdbc.sql("""
                UPDATE park_device_command
                   SET status=:status, result=:status, replied_at=UTC_TIMESTAMP(3)
                 WHERE command_id=:id AND tenant_id=:tenant AND project_id=:project AND device_id=:device
                   AND status IN ('CREATED','PUBLISHED','ACKNOWLEDGED') AND attempted_at IS NOT NULL
                   AND expires_at >= UTC_TIMESTAMP(3) AND simulated=1
                """).param("id", id).param("tenant", event.device().tenantId()).param("project", event.device().projectId())
                .param("device", event.device().id()).param("status", status).update();
        if (changed != 0) {
            gateResult(id, status);
        }
    }

    public void gateResult(String id, String status) {
        jdbc.sql("UPDATE park_gate_log SET result=:status WHERE command_id=:id")
                .param("status", status).param("id", id).update();
    }

    private boolean gate(CommandType type) {
        return type == CommandType.OPEN_GATE || type == CommandType.CLOSE_GATE;
    }
}
