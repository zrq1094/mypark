package cn.iocoder.yudao.module.parkingdevice.driver.huaxia;

import cn.iocoder.yudao.module.parkingdevice.core.model.EncodedCommand;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

public enum HuaxiaAction {
    OPEN("ioOutput"), CLOSE("ioOutput"), TRIGGER("sfTrigger"),
    FLEET_ON("motorCade"), FLEET_OFF("motorCade"),
    FLEET_STATUS("getMotorCadeStatus"), VERSION("getVerInfo"), LED("rs485Transmit"),
    LIST_ADD("listAdd"), LIST_DELETE("listDel"), LIST_CLEAR("listDelAll");

    private final String cmd;
    HuaxiaAction(String cmd) { this.cmd = cmd; }

    public boolean query() { return this == VERSION || this == FLEET_STATUS; }
    public boolean gate() { return this == OPEN || this == CLOSE || this == FLEET_ON || this == FLEET_OFF; }
    public boolean listCommand() { return this == LIST_ADD || this == LIST_DELETE || this == LIST_CLEAR; }

    public record Plate(String plateNum, String startTime, String endTime) {}

    public EncodedCommand encodeList(ObjectMapper mapper, String serial, String id, Instant at, java.util.List<Plate> plates) {
        if (!listCommand() || (this == LIST_CLEAR) != plates.isEmpty() || plates.size() > 100)
            throw new IllegalArgumentException("Invalid camera list");
        var body = mapper.createObjectNode().put("cmd", cmd).put("msgId", id).put("utcTs", at.getEpochSecond());
        if (this != LIST_CLEAR) {
            var data = body.putArray("listData");
            for (var plate : plates) {
                var row = data.addObject().put("plateNum", plate.plateNum());
                if (this == LIST_ADD) row.put("type", "W").put("startTime", plate.startTime()).put("endTime", plate.endTime());
            }
        }
        return new EncodedCommand("/device/" + serial + "/get", body.toString().getBytes(StandardCharsets.UTF_8));
    }

    public boolean opens() { return this == OPEN || this == FLEET_ON; }
    public String dbType() { return "HX_" + name(); }
    public String response() { return cmd + "Rsp"; }

    public static boolean isReply(String command) {
        for (var action : values()) if (action.response().equals(command)) return true;
        return false;
    }

    public static String nextId(Instant at) {
        return Long.toString(at.toEpochMilli()) + UUID.randomUUID().toString().substring(0,7);
    }

    public EncodedCommand encode(ObjectMapper mapper, String serial, String id, Instant at) {
        var body = mapper.createObjectNode().put("cmd",cmd).put("msgId",id).put("utcTs",at.getEpochSecond());
        switch (this) {
            case LIST_ADD, LIST_DELETE, LIST_CLEAR -> throw new IllegalArgumentException("Use encodeList");
            case LED -> throw new IllegalArgumentException("LED requires a formatted frame");
            case OPEN, CLOSE -> body.putObject("gpioData").put("ioNum", this == OPEN ? "io1" : "io2").put("action","on");
            case FLEET_ON, FLEET_OFF -> body.put("action",this == FLEET_ON ? "on" : "off");
            default -> { }
        }
        return new EncodedCommand("/device/" + serial + "/get", body.toString().getBytes(StandardCharsets.UTF_8));
    }

    public String feedback(JsonNode data) {
        String status = data.path("status").asText();
        if (!"ok".equals(status)) return status.substring(0, Math.min(100,status.length()));
        if (this == LED) return "相机已接受透传请求";
        if (this == FLEET_STATUS) return switch (data.path("action").asText()) {
            case "on" -> "车队模式已开启";
            case "off" -> "车队模式已关闭";
            default -> "未返回开关状态";
        };
        if (this == VERSION) {
            String result = "应用 " + data.path("appVer").asText("—") + " / MQTT " + data.path("mqttVer").asText("—");
            if (data.has("supportTts")) result += data.path("supportTts").asInt() == 1 ? " / 支持语音" : " / 不支持语音";
            return result.substring(0, Math.min(110,result.length()));
        }
        return "ok";
    }
}
