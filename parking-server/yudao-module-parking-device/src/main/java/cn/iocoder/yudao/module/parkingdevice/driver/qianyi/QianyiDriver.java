package cn.iocoder.yudao.module.parkingdevice.driver.qianyi;

import cn.iocoder.yudao.module.parkingdevice.core.capability.DeviceCapability;
import cn.iocoder.yudao.module.parkingdevice.core.driver.DeviceDriver;
import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

@Component
public class QianyiDriver implements DeviceDriver {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);

    public String getBrand() { return "QY"; }
    public boolean supports(DeviceContext device) {
        return getBrand().equals(device.brand()) && "4.23".equals(device.protocolVersion());
    }
    public Set<DeviceCapability> getCapabilities(DeviceContext device) {
        var caps = EnumSet.of(DeviceCapability.HEARTBEAT, DeviceCapability.PLATE_RECOGNITION,
                DeviceCapability.PASSAGE_CONFIRMED, DeviceCapability.OPEN_GATE, DeviceCapability.CLOSE_GATE, DeviceCapability.CAPTURE);
        if (device.hasDisplayBoard()) caps.addAll(Set.of(DeviceCapability.LED_DISPLAY,DeviceCapability.VOICE));
        return caps;
    }
    public EncodedCommand encode(DeviceContext device, DeviceCommand command) {
        throw new ProtocolException("NOT_SUPPORTED");
    }

    private static JsonNode parse(byte[] payload) {
        try {
            return JSON.readTree(payload);
        } catch (IOException ex) {
            throw new ProtocolException("INVALID_JSON");
        }
    }

    public static String registrationSerial(byte[] payload) {
        if (payload.length > 245760) return "";
        try {
            return parse(payload).path("sn").asText("");
        } catch (ProtocolException ex) {
            return "";
        }
    }

    public List<DeviceEvent> decode(DeviceContext device, String topic, byte[] payload) {
        var root = parse(payload);
        String sn = device.deviceSn();
        String cmd = root.path("cmd").asText("");
        boolean registration = "camera_register".equals(cmd);
        String up = registration ? root.path("pubtopic").asText("aiot/plate/" + sn) : topic;
        String product = QianyiTopics.product(sn, up);
        if (registration != "/serverAll".equals(topic)
                || ((registration || root.has("sn") || "mqtt_herat".equals(cmd))
                    && !sn.equals(root.path("sn").textValue()))
                || registration && !QianyiTopics.down(sn,product).equals(root.path("subtopic").textValue())
                || root.has("product_key") && !QianyiTopics.matchesProduct(product,root.path("product_key").textValue())
                || !registration && !"mqtt_herat".equals(cmd) && device.qyProduct()!=null && !device.qyProduct().equals(product)) {
            throw new ProtocolException("IDENTITY_MISMATCH");
        }
        String id = root.path("msg_id").asText("");
        // Some firmware omits msg_id on the last will.
        if ("offline".equals(cmd) && !root.has("msg_id")) id = UUID.randomUUID().toString();
        else if (!id.matches("[0-9]{13}[a-zA-Z0-9]{7}")
                && !(("result".equals(cmd) || "mqtt_herat".equals(cmd)) && id.matches("[0-9]{11,12}"))) {
            throw new ProtocolException("INVALID_MESSAGE_ID");
        }
        ObjectNode data = JSON.createObjectNode().put("cmd", cmd).put("qyProduct",product);
        Instant now = Instant.now();
        if (cmd.endsWith("_rsp")) {
            // Standard firmware can omit sn. The topic must match the previously learned
            // product and serial. Explicit sn is always checked above, even when null.
            // DeviceCommandService also requires a matching, unexpired pending command.
            if (!root.has("sn") && (product.isEmpty() || !product.equals(device.qyProduct())))
                throw new ProtocolException("IDENTITY_MISMATCH");
            String status = root.path("status").asText("");
            if ("barrieState_rsp".equals(cmd)) {
                if (!root.path("open_state").isInt() || !root.path("close_state").isInt())
                    throw new ProtocolException("INVALID_STATE");
                if (!root.has("status")) status = "ok";
            }
            data.put("status",status).put("type",root.path("type").asText(""));
            return List.of(new DeviceEvent(device,id,EventType.COMMAND_REPLY,now,false,data,true));
        }
        if ("ioinput".equals(cmd)) {
            long seconds = root.path("utc_ts").asLong(0);
            if (!sn.equals(root.path("sn").textValue()) || !root.path("ionum").isInt()
                    || !root.path("iostatus").isInt() || !root.path("utc_ts").isIntegralNumber()
                    || seconds < 946684800 || seconds > now.getEpochSecond()+3)
                throw new ProtocolException("INVALID_INPUT");
            data.put("ionum",root.get("ionum").intValue()).put("iostatus",root.get("iostatus").intValue());
            Instant at = Instant.ofEpochSecond(seconds);
            return List.of(new DeviceEvent(device,id,EventType.GATE_STATUS,at,at.isBefore(now.minusSeconds(20)),data,true));
        }
        if ("result".equals(cmd)) {
            var ts = root.path("utc_ts");
            if (!ts.isIntegralNumber() || !ts.canConvertToLong() || ts.longValue() < 946684800
                    || ts.longValue() > now.getEpochSecond() + 30) throw new ProtocolException("INVALID_EVENT_TIME");
            Instant at = Instant.ofEpochSecond(ts.longValue());
            String type = root.path("type").asText("");
            if (!Set.of("online", "offline").contains(type)) throw new ProtocolException("INVALID_EVENT");
            boolean history = type.equals("offline") || at.isBefore(now.minusSeconds(30));
            String plate = root.path("plate_num").textValue();
            if (plate == null || plate.isBlank() || plate.length() > 24 || plate.chars().anyMatch(Character::isISOControl)
                    || root.path("plate_encryption_state").asInt(0) != 0) throw new ProtocolException("INVALID_PLATE");
            if (Set.of("无牌车","无牌","无车牌").contains(plate.strip()) || "null".equalsIgnoreCase(plate.strip()) || !root.path("plate_val").asBoolean(true)) data.put("noPlate", true);
            else data.put("plateNo", plate.strip());
            String color = root.path("plate_color").asText("").strip();
            if (!color.isEmpty() && color.length() <= 16) data.put("plateColor",color);
            data.put("triggerType", root.path("trigger_type").asText(""));
            for (String key : List.of("full","plate")) {
                String path = root.path(key + "_pic_path").textValue();
                if (validPicturePath(path)) {
                    data.put("externalPictures",true).put(key + "PicPath",path);
                }
                String image = root.path(key + "_pic").textValue();
                if (image != null && !image.isBlank()) data.put(key + "Pic", image);
            }
            String trigger = data.path("triggerType").asText();
            boolean realtime = sn.equals(root.path("sn").textValue())
                    && (!root.has("AeType") || root.path("AeType").isInt() && root.path("AeType").intValue()==0)
                    && !history && !at.isAfter(now.plusSeconds(3))
                    && !at.isBefore(now.minusSeconds(25))
                    && (Set.of("video","hwtrigger").contains(trigger) || (data.has("noPlate") && "swtrigger".equals(trigger)))
                    && (!root.has("plate_val") || root.path("plate_val").isBoolean())
                    && (!root.has("plate_encryption_state") || root.path("plate_encryption_state").isInt());
            data.put("reportedDirection",root.path("inout").asText(""));
            if (realtime && data.has("noPlate") && Set.of("无牌车","无牌","无车牌").contains(plate.strip()))
                data.put("scanEligible",true);
            realtime = realtime && data.has("plateNo");
            boolean live = realtime && device.liveGate();
            if (realtime && !live && "EXIT".equals(device.direction()))
                data.put("exitPlatePrompt",true);
            return List.of(new DeviceEvent(device, id, history ? EventType.HISTORY_RECORD : EventType.PLATE_RECOGNITION,
                    at, history, data, !live));
        }
        EventType event = switch (cmd) {
            case "camera_register" -> EventType.DEVICE_ONLINE;
            case "mqtt_herat" -> EventType.HEARTBEAT;
            case "offline" -> EventType.DEVICE_OFFLINE;
            default -> throw new ProtocolException("NOT_SUPPORTED");
        };
        return List.of(new DeviceEvent(device, id, event, now, false, data, true));
    }

    // Only store object paths. The lane binding selects the bucket and credentials.
    // A bad picture reference must not discard the accompanying recognition.
    private static boolean validPicturePath(String path) {
        if (path == null || path.length() > 1024 || path.getBytes(StandardCharsets.UTF_8).length > 1024)
            return false;
        String key = path.startsWith("/") ? path.substring(1) : path;
        if (!key.startsWith("picture/") || !key.toLowerCase(Locale.ROOT).matches(".*[.](jpg|jpeg|png)")
                || key.chars().anyMatch(c -> Character.isISOControl(c) || "\\:?#%".indexOf(c)>=0)) return false;
        for (String part : key.split("/")) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }

    public EncodedCommand response(DeviceEvent event) {
        String cmd = event.data().path("cmd").asText("");
        if (!Set.of("camera_register", "result", "ioinput").contains(cmd)) return null;
        var reply = JSON.createObjectNode().put("cmd", cmd + "_rsp").put("status", "ok").put("msg_id", event.eventId());
        return new EncodedCommand(QianyiTopics.down(event.device().deviceSn(),event.data().path("qyProduct").asText("")),
                reply.toString().getBytes(StandardCharsets.UTF_8));
    }
}
