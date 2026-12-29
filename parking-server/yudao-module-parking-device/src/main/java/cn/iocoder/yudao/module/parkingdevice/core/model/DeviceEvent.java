package cn.iocoder.yudao.module.parkingdevice.core.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Locale;

public record DeviceEvent(DeviceContext device, String eventId, EventType eventType, Instant occurredAt,
                          boolean historical, JsonNode data, boolean observationOnly) {
    public DeviceEvent(DeviceContext device, String eventId, EventType type, Instant time, boolean historical, JsonNode data) {
        this(device, eventId, type, time, historical, data, false);
    }

    public String plateNo() {
        String plate = data.path("plateNo").asText("").strip().toUpperCase(Locale.ROOT);
        return plate.isEmpty() || plate.length() > 24 ? null : plate;
    }
}
