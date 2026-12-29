package cn.iocoder.yudao.module.parkingdevice.driver.generic;

import cn.iocoder.yudao.module.parkingdevice.core.capability.DeviceCapability;
import cn.iocoder.yudao.module.parkingdevice.core.driver.DeviceDriver;
import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class GenericMqttDriver implements DeviceDriver {
    private static final Pattern EVENT_ID = Pattern.compile("[A-Za-z0-9_-]{1,100}");
    private static final Map<String, Set<EventType>> UPSTREAM = Map.of(
            "heartbeat", Set.of(EventType.HEARTBEAT),
            "status", Set.of(EventType.DEVICE_ONLINE, EventType.DEVICE_OFFLINE),
            "recognition", Set.of(EventType.PLATE_RECOGNITION, EventType.HISTORY_RECORD),
            "passage", Set.of(EventType.PASSAGE_CONFIRMED),
            "gate", Set.of(EventType.GATE_STATUS),
            "reply", Set.of(EventType.COMMAND_REPLY),
            "alarm", Set.of(EventType.DEVICE_ALARM),
            "image", Set.of(EventType.IMAGE_UPLOAD));
    private final ObjectMapper json;

    public GenericMqttDriver(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public String getBrand() {
        return "GENERIC";
    }

    @Override
    public boolean supports(DeviceContext context) {
        return getBrand().equals(context.brand()) && "1.0".equals(context.protocolVersion());
    }

    @Override
    public List<DeviceEvent> decode(DeviceContext context, String topic, byte[] payload) {
        String prefix = "parking/" + context.deviceSn() + "/up/";
        if (!topic.startsWith(prefix)) {
            throw new ProtocolException("UNEXPECTED_TOPIC");
        }
        try {
            JsonNode message = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(payload);
            if (message == null || !message.isObject()
                    || !context.deviceSn().equals(message.path("deviceSn").asText())
                    || !context.brand().equals(message.path("brand").asText())) {
                throw new ProtocolException("IDENTITY_MISMATCH");
            }
            EventType type = EventType.valueOf(message.path("eventType").asText());
            String eventId = message.path("eventId").asText();
            JsonNode historical = message.path("historical");
            JsonNode data = message.path("data");
            if (!EVENT_ID.matcher(eventId).matches() || !historical.isBoolean() || !data.isObject()
                    || !UPSTREAM.getOrDefault(topic.substring(prefix.length()), Set.of()).contains(type)) {
                throw new ProtocolException("INVALID_EVENT");
            }
            Instant occurredAt = Instant.parse(message.path("occurredAt").asText());
            return List.of(new DeviceEvent(context, eventId, type, occurredAt,
                    historical.asBoolean() || type == EventType.HISTORY_RECORD, data));
        } catch (IOException | IllegalArgumentException | DateTimeParseException exception) {
            throw new ProtocolException("INVALID_EVENT");
        }
    }

    @Override
    public EncodedCommand encode(DeviceContext context, DeviceCommand command) {
        DeviceCapability required;
        try {
            required = DeviceCapability.valueOf(command.action().name());
        } catch (IllegalArgumentException exception) {
            throw new ProtocolException("NOT_SUPPORTED");
        }
        if (!getCapabilities(context).contains(required)) {
            throw new ProtocolException("NOT_SUPPORTED");
        }
        ObjectNode envelope = json.createObjectNode()
                .put("commandId", command.commandId()).put("eventId", command.eventId())
                .put("deviceSn", context.deviceSn()).put("action", command.action().name())
                .put("issuedAt", command.issuedAt().toString()).put("expireSeconds", command.expireSeconds());
        envelope.set("data", command.data());
        try {
            return new EncodedCommand("parking/" + context.deviceSn() + "/down/" + command.action().topic(),
                    json.writeValueAsBytes(envelope));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode command", exception);
        }
    }

    @Override
    public Set<DeviceCapability> getCapabilities(DeviceContext context) {
        return Set.of(DeviceCapability.HEARTBEAT, DeviceCapability.PLATE_RECOGNITION, DeviceCapability.PASSAGE_CONFIRMED);
    }
}
