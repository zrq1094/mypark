package cn.iocoder.yudao.module.parkingdevice.handler;

import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceEvent;
import cn.iocoder.yudao.module.parkingdevice.core.model.EventType;
import cn.iocoder.yudao.module.parkingdevice.core.registry.DriverRegistry;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.service.DeviceCommandService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cn.iocoder.yudao.module.parkingdevice.core.model.EncodedCommand;
import cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiDriver;
import cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiTopics;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class DeviceInbox {
    private static final Pattern SERIAL = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final int MAX_PACKET = 245_760;
    private final Map<Long, Window> traffic = new HashMap<>();
    private final DeviceStore store;
    private final DriverRegistry registry;
    private final DeviceCommandService commands;
    private final ApplicationEventPublisher publisher;
    private final MessageRedactor redactor;
    private final ObjectMapper json;

    public DeviceInbox(DeviceStore store, DriverRegistry registry, DeviceCommandService commands,
            ApplicationEventPublisher publisher, MessageRedactor redactor, ObjectMapper json) {
        this.store = store;
        this.registry = registry;
        this.commands = commands;
        this.publisher = publisher;
        this.redactor = redactor;
        this.json = json;
    }

    @Transactional
    public EncodedCommand receive(String topic, int qos, byte[] payload) {
        String[] parts = topic.split("/", -1);
        boolean registration = "/serverAll".equals(topic);
        String standardSn = QianyiTopics.serial(topic);
        boolean qy = registration || standardSn != null || parts.length == 3 && "aiot".equals(parts[0]) && "plate".equals(parts[1]);
        boolean vzReply = parts.length == 6 && "device".equals(parts[0]) && "message".equals(parts[2])
                && "down".equals(parts[3]) && "reply".equals(parts[5]);
        boolean vz = vzReply || parts.length == 5 && "device".equals(parts[0]) && "message".equals(parts[2])
                && "up".equals(parts[3]) && ("ivs_result".equals(parts[4]) || "ivs_result_offline".equals(parts[4]));
        boolean vzHeartbeat = parts.length == 6 && "$".equals(parts[0]) && "device".equals(parts[1])
                && "message".equals(parts[3]) && "up".equals(parts[4]) && "keep_alive".equals(parts[5]);
        if (!qy && !vz && !vzHeartbeat && parts.length != 4) return null;
        boolean nativeTopic = parts.length == 4 && parts[0].isEmpty() && "device".equals(parts[1]) && "update".equals(parts[3]);
        if (!qy && !vz && !vzHeartbeat && !nativeTopic && !("parking".equals(parts[0]) && "up".equals(parts[2]))) return null;
        if (qos != 1 && !((nativeTopic || qy || vz || vzHeartbeat) && qos == 0)) return null;
        String serial = registration ? QianyiDriver.registrationSerial(payload)
                : standardSn != null ? standardSn : qy || nativeTopic || vzHeartbeat ? parts[2] : parts[1];
        if (!SERIAL.matcher(serial).matches() || payload.length > (nativeTopic || vz || qy ? 6 * 1024 * 1024 : MAX_PACKET)) {
            return null;
        }
        var context = store.bySerial(serial);
        if (context.isEmpty() || !serial.equals(context.get().deviceSn())) {
            return null;
        }
        var device = context.get();
        if (qy != "QY".equals(device.brand())) return null;
        if ((vz || vzHeartbeat) != "VZ".equals(device.brand())) return null;
        if (nativeTopic && !"HX".equals(device.brand())) return null;
        long second = Instant.now().getEpochSecond();
        Window window = traffic.get(device.id());
        int count = window != null && window.second() == second ? window.count() + 1 : 1;
        traffic.put(device.id(), new Window(second, count));
        if (count > 60) {
            return null;
        }
        try {
            var driver = registry.get(device);
            for (DeviceEvent event : driver.decode(device, topic, payload)) {
                if (event.occurredAt().isBefore(Instant.parse("2000-01-01T00:00:00Z"))
                        || event.occurredAt().isAfter(Instant.now().plusSeconds(30))) {
                    throw new ProtocolException("INVALID_EVENT_TIME");
                }
                if ((nativeTopic || vzReply || qy) && event.eventType() == EventType.COMMAND_REPLY) {
                    if (!commands.huaxiaReply(event)) throw new ProtocolException("UNMATCHED_REPLY");
                    if ("ok".equals(event.data().path("status").asText())) {
                        if (!event.device().auxiliary()) publisher.publishEvent(event);
                    }
                    store.inbound(event, topic, qos, redactor.clean(payload), redactor.clean(event.data()).toString(), "PROCESSED");
                    return null;
                }
                if (event.eventType() == EventType.HX_VERIFY) {
                    if (!nativeTopic || !"HX".equals(device.brand())) return null;
                    EncodedCommand reply = driver.response(event);
                    return store.inbound(event, topic, qos, redactor.clean(payload), null, "REPLY_READY") ? reply : null;
                }
                accept(event, topic, qos, payload);
                EncodedCommand reply = driver.response(event);
                if (reply != null) return reply;
            }
        } catch (ProtocolException exception) {
            if (nativeTopic) recordRejectedPlate(device, payload, exception.getMessage());
            store.message(device, null, "UP", "INVALID", topic, qos, null, redactor.clean(payload), null, exception.getMessage());
        }
        return null;
    }

    // Keep diagnostic results separate from passage processing. Never trust a failed plate or another device's ID.
    private void recordRejectedPlate(cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext device,
                                     byte[] payload, String reason) {
        if ("INVALID_JSON".equals(reason) || "IDENTITY_MISMATCH".equals(reason)) return;
        try {
            var root = json.readTree(payload);
            if (!"plateResult".equals(root.path("cmd").asText()) || !device.deviceSn().equals(root.path("devId").asText())) return;
            String id = root.path("msgId").asText("");
            if (!id.matches("[0-9]{13}[0-9A-Za-z]{7}")) id = "invalid-" + java.util.UUID.randomUUID();
            var content = root.path("content");
            long seconds = content.path("triggerTime").asLong(0);
            Instant now = Instant.now();
            Instant at = seconds >= 946684800 && seconds <= now.getEpochSecond() + 30 ? Instant.ofEpochSecond(seconds) : now;
            store.recognition(device, id, null, reason,
                    "offline".equals(content.path("type").asText()) || at.isBefore(now.minusSeconds(25)), at);
        } catch (java.io.IOException ignored) {
            // Malformed messages remain in the diagnostic log.
        }
    }

    private void accept(DeviceEvent event, String topic, int qos, byte[] payload) {
        var normalized = json.createObjectNode().put("eventId", event.eventId())
                .put("eventType", event.eventType().name()).put("tenantId", event.device().tenantId())
                .put("projectId", event.device().projectId()).put("laneId", event.device().laneId())
                .put("deviceId", event.device().id()).put("occurredAt", event.occurredAt().toString())
                .put("historical", event.historical());
        normalized.set("data", redactor.clean(event.data()));
        if (!store.inbound(event, topic, qos, redactor.clean(payload), normalized.toString(), "PROCESSED")) {
            return;
        }
        if (event.eventType() == EventType.PLATE_RECOGNITION || event.eventType() == EventType.HISTORY_RECORD) {
            String plate = event.plateNo();
            store.recognition(event.device(), event.eventId(), plate, plate == null ? "NO_PLATE" : "RECOGNIZED",
                    event.historical(), event.occurredAt());
        }
        if (!event.historical()) {
            boolean online = event.eventType() != EventType.DEVICE_OFFLINE;
            if (online) {
                store.seen(event);
            }
            store.presence(event.device(), online, event.eventType().name());
            if (event.eventType() == EventType.COMMAND_REPLY) {
                commands.reply(event);
            }
            if (event.eventType() == EventType.DEVICE_ALARM) {
                String reason = redactor.clean(event.data()).path("code").asText("DEVICE_ALARM");
                store.alarm(event, reason.substring(0, Math.min(240, reason.length())));
            }
        }
        if (!event.device().auxiliary()) publisher.publishEvent(event);
    }

    private record Window(long second, int count) {}
}
