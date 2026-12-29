package cn.iocoder.yudao.module.parkingdevice.core.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

public record DeviceCommand(String commandId, String eventId, CommandType action, Instant issuedAt, int expireSeconds,
                            JsonNode data) {
}
