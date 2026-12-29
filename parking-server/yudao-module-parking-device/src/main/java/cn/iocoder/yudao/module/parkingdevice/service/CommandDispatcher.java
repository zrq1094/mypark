package cn.iocoder.yudao.module.parkingdevice.service;

import cn.iocoder.yudao.module.parkingdevice.core.model.CommandType;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceCommand;
import cn.iocoder.yudao.module.parkingdevice.core.registry.DriverRegistry;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.mqtt.MqttTransport;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

@Component
public class CommandDispatcher {
    private final JdbcClient jdbc;
    private final DeviceStore store;
    private final DriverRegistry registry;
    private final DeviceCommandService commands;
    private final MqttTransport transport;
    private final ObjectMapper json;
    private final int offlineSeconds;
    private final int retainDays;
    private final boolean simulationEnabled;

    public CommandDispatcher(JdbcClient jdbc, DeviceStore store, DriverRegistry registry,
            DeviceCommandService commands, MqttTransport transport, ObjectMapper json,
            @Value("${mr.mqtt.offline-seconds:90}") int offlineSeconds,
            @Value("${mr.mqtt.retain-days:14}") int retainDays,
            @Value("${mr.environment:prod}") String environment) {
        this.jdbc = jdbc;
        this.store = store;
        this.registry = registry;
        this.commands = commands;
        this.transport = transport;
        this.json = json;
        this.offlineSeconds = offlineSeconds;
        this.retainDays = retainDays;
        this.simulationEnabled = "dev".equals(environment) || "test".equals(environment);
    }

    @Scheduled(fixedDelay = 300, initialDelay = 1500)
    public void send() {
        jdbc.sql("""
                UPDATE park_device_command
                   SET status=IF(attempted_at IS NULL,'EXPIRED','TIMEOUT'),result='NO_TIMELY_EXECUTION_RESULT'
                 WHERE status IN ('CREATED','PUBLISHED','ACKNOWLEDGED') AND expires_at < UTC_TIMESTAMP(3)
                """).update();
        jdbc.sql("""
                UPDATE park_gate_log g JOIN park_device_command c ON c.command_id=g.command_id
                   SET g.result=c.status
                 WHERE c.status IN ('EXPIRED','TIMEOUT') AND g.result<>c.status
                """).update();
        if (transport.isConnected()) dispatchLaneOpens();
        if (!simulationEnabled || !transport.isConnected()) {
            return;
        }
        var pending = jdbc.sql("""
                SELECT command_id,device_id,event_id,plate_no,command_type,payload,created_at,expires_at
                  FROM park_device_command
                 WHERE status='CREATED' AND attempted_at IS NULL AND simulated=1 AND expires_at > UTC_TIMESTAMP(3)
                 ORDER BY id LIMIT 40
                """).query(Pending.class).list();
        for (Pending command : pending) {
            var device = store.byId(command.deviceId());
            if (device.isEmpty() || device.get().auxiliary() || !device.get().simulator() || !device.get().online()) {
                settleUnsent(command.commandId(), "CANCELLED", "DEVICE_OFFLINE");
                continue;
            }
            int claimed = jdbc.sql("""
                    UPDATE park_device_command SET attempted_at=UTC_TIMESTAMP(3)
                     WHERE command_id=:id AND status='CREATED'
                       AND attempted_at IS NULL AND expires_at > UTC_TIMESTAMP(3)
                    """).param("id", command.commandId()).update();
            if (claimed == 0 || Instant.now().isAfter(command.expiresAt().toInstant(ZoneOffset.UTC))) {
                continue;
            }
            try {
                var encoded = registry.get(device.get()).encode(device.get(), new DeviceCommand(command.commandId(),
                        command.eventId(), CommandType.valueOf(command.commandType()),
                        command.createdAt().toInstant(ZoneOffset.UTC), 5, json.readTree(command.payload())));
                transport.publish(encoded);
                jdbc.sql("""
                        UPDATE park_device_command SET published_at=UTC_TIMESTAMP(3),
                            status=IF(status='CREATED','PUBLISHED',status)
                        WHERE command_id=:id
                        """).param("id", command.commandId()).update();
                store.message(device.get(), null, "DOWN", command.commandType(), encoded.topic(), 1, command.plateNo(),
                        new String(encoded.payload(), java.nio.charset.StandardCharsets.UTF_8), null, "PUBLISHED");
            } catch (MqttException exception) {
                // A timeout may still have reached the device. The claim remains and must not be retried.
            } catch (RuntimeException | JsonProcessingException exception) {
                settleUnsent(command.commandId(), "FAILED", "ENCODE_ERROR");
            }
        }
    }

    private void dispatchLaneOpens() {
        var pending = jdbc.sql("""
                SELECT c.command_id,c.device_id,c.tenant_id,c.project_id,c.lane_id,c.plate_no,c.created_at,c.expires_at,p.direction,c.command_type,
                       CASE WHEN c.operator_id IS NOT NULL AND c.event_id LIKE 'desk-%' THEN 1 ELSE 0 END AS desk
                FROM park_device_command c JOIN park_pass_record p ON p.device_id=c.device_id AND p.event_id=c.event_id
                    AND p.tenant_id=c.tenant_id AND p.project_id=c.project_id AND p.lane_id=c.lane_id
                WHERE c.status='CREATED' AND c.attempted_at IS NULL AND c.simulated=0 AND c.command_type IN ('HX_OPEN','VZ_OPEN','QY_OPEN')
                    AND c.expires_at>UTC_TIMESTAMP(3) AND p.historical=0 AND p.plate_no=c.plate_no
                    AND p.decision IN ('PENDING_ENTRY','PENDING_EXIT') ORDER BY c.id LIMIT 40
                """).query(LaneOpen.class).list();
        for (var row : pending) {
            var device = store.byId(row.deviceId()).filter(d -> (row.desk() ? commands.manualGateReady(d) : d.liveGate()) && d.online() && row.commandType().equals(d.brand()+"_OPEN")
                    && d.tenantId()==row.tenantId() && d.projectId()==row.projectId() && d.laneId()==row.laneId()
                    && d.direction().equals(row.direction()));
            if (device.isEmpty()) {
                settleUnsent(row.commandId(), "CANCELLED", "DEVICE_UNAVAILABLE");
                continue;
            }
            int claimed = jdbc.sql("""
                    UPDATE park_device_command SET attempted_at=UTC_TIMESTAMP(3)
                    WHERE command_id=? AND status='CREATED' AND simulated=0 AND attempted_at IS NULL
                        AND expires_at>UTC_TIMESTAMP(3)
                    """).param(row.commandId()).update();
            if (claimed != 1) continue;
            var d = device.get();
            var encoded = cn.iocoder.yudao.module.parkingdevice.driver.vz.VzCommands
                    .open(json,d,row.commandId(),row.createdAt().toInstant(ZoneOffset.UTC));
            try {
                transport.publishOnce(encoded,row.expiresAt().toInstant(ZoneOffset.UTC).toEpochMilli());
                jdbc.sql("""
                        UPDATE park_device_command SET published_at=UTC_TIMESTAMP(3),
                            status=CASE WHEN status='CREATED' THEN 'PUBLISHED' ELSE status END WHERE command_id=?
                        """).param(row.commandId()).update();
                store.message(d,null,"DOWN",row.commandType(),encoded.topic(),0,row.plateNo(),
                        new String(encoded.payload(),java.nio.charset.StandardCharsets.UTF_8),null,"PUBLISHED");
            } catch (MqttException ignored) {
                // Delivery is uncertain. The claim prevents retries after a reconnect.
            }
        }
    }

    private record LaneOpen(String commandId, long deviceId, long tenantId, long projectId, long laneId,
                            String plateNo, LocalDateTime createdAt, LocalDateTime expiresAt, String direction, String commandType, boolean desk) {}

    private void settleUnsent(String id, String state, String result) {
        int updated = jdbc.sql("""
                UPDATE park_device_command SET status=:state,result=:result
                 WHERE command_id=:id AND status='CREATED'
                """).param("id", id).param("state", state).param("result", result).update();
        if (updated != 0) {
            commands.gateResult(id, state);
        }
    }

    @Scheduled(fixedDelay = 5000)
    public void expirePresence() {
        store.timeoutOffline(offlineSeconds);
    }

    @Scheduled(fixedDelay = 60000)
    public void retention() {
        store.purgeLogs(Instant.now().minus(Math.max(1, retainDays), ChronoUnit.DAYS));
    }

    private record Pending(String commandId, long deviceId, String eventId, String plateNo,
                           String commandType, String payload, LocalDateTime createdAt, LocalDateTime expiresAt) {}
}
