package cn.iocoder.yudao.module.parkingdevice.driver.huaxia;

import cn.iocoder.yudao.module.parkingdevice.core.capability.DeviceCapability;
import cn.iocoder.yudao.module.parkingdevice.core.driver.DeviceDriver;
import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import cn.iocoder.yudao.module.parkingdevice.driver.led.S100Protocol;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;

@Component
public class HuaxiaDriver implements DeviceDriver {
    private final ObjectMapper json;

    private final CameraSecrets secrets;

    public HuaxiaDriver(ObjectMapper json, CameraSecrets secrets) {
        this.secrets = secrets;
        this.json = json;
    }

    @Override public String getBrand() { return "HX"; }

    @Override public boolean supports(DeviceContext device) {
        return getBrand().equals(device.brand()) && "1.21".equals(device.protocolVersion());
    }

    @Override public Set<DeviceCapability> getCapabilities(DeviceContext device) {
        if (!device.hasDisplayBoard()) return Set.of(DeviceCapability.HEARTBEAT, DeviceCapability.PLATE_RECOGNITION);
        return Set.of(DeviceCapability.HEARTBEAT, DeviceCapability.PLATE_RECOGNITION,
                DeviceCapability.LED_DISPLAY, DeviceCapability.VOICE);
    }

    @Override public EncodedCommand encode(DeviceContext device, DeviceCommand command) {
        throw new ProtocolException("NOT_SUPPORTED");
    }

    private static String md5(String value) {
        return org.springframework.util.DigestUtils.md5DigestAsHex(value.getBytes(StandardCharsets.UTF_8))
                .toUpperCase(java.util.Locale.ROOT);
    }

    @Override public EncodedCommand response(DeviceEvent event) {
        if (event.eventType() == EventType.HX_VERIFY && !event.historical() && supports(event.device())) {
            String password = secrets.read(event.device());
            if (password == null) throw new ProtocolException("VERIFY_REQUIRED");
            var body = json.createObjectNode().put("cmd", "encryptVerifyRsp").put("msgId", event.eventId())
                    .put("signStr", md5(event.data().get("challengeDigest").asText() + md5(password))).put("status", "ok");
            return new EncodedCommand("/device/" + event.device().deviceSn() + "/get",
                    body.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (event.eventType() != EventType.HEARTBEAT || event.historical()) return null;
        ObjectNode body = json.createObjectNode().put("cmd", "heartbeatRsp")
                .put("msgId", event.eventId()).put("status", "ok");
        return new EncodedCommand("/device/" + event.device().deviceSn() + "/get",
                body.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Override public List<DeviceEvent> decode(DeviceContext device, String topic, byte[] payload) {
        if (!topic.equals("/device/" + device.deviceSn() + "/update")) throw new ProtocolException("UNEXPECTED_TOPIC");
        JsonNode root;
        try {
            root = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(payload);
        } catch (IOException e) {
            throw new ProtocolException("INVALID_JSON");
        }
        // V1.21 command replies may omit devId. These also require a matching pending command.
        boolean captureAck = root != null && "captureRsp".equals(root.path("cmd").asText());
        boolean reply = root != null && (captureAck || HuaxiaAction.isReply(root.path("cmd").asText()));
        if (root == null || ((!reply || root.has("devId")) && !device.deviceSn().equals(root.path("devId").textValue()))) {
            throw new ProtocolException("IDENTITY_MISMATCH");
        }
        String id = root.path("msgId").asText("");
        if (!root.path("msgId").isTextual() || !id.matches("[0-9]{13}[0-9A-Za-z]{7}")) {
            throw new ProtocolException("INVALID_MSG_ID");
        }
        // V1.21 verification requests carry camTime instead of utcTs.
        String command = root.path("cmd").asText();
        if ("encryptVerify".equals(command)) {
            if ((root.has("action") && !"conn".equals(root.path("action").textValue()))
                    || !"1.0".equals(root.path("version").textValue())
                    || !root.path("tmpStr").isTextual() || root.path("tmpStr").asText().isBlank()
                    || root.path("tmpStr").asText().length() > 120) {
                throw new ProtocolException("INVALID_VERIFY");
            }
            JsonNode camTime = root.has("CamTime") ? root.path("CamTime") : root.path("camTime");
            if ((!camTime.isTextual() && !camTime.isIntegralNumber()) || camTime.asText().isBlank()
                    || camTime.asText().length() > 120) throw new ProtocolException("INVALID_VERIFY");
            String digest = md5(root.path("devId").asText() + camTime.asText() + root.path("tmpStr").asText());
            Instant time = Instant.ofEpochMilli(Long.parseLong(id.substring(0, 13)));
            if (time.isBefore(Instant.now().minusSeconds(30))) throw new ProtocolException("STALE_VERIFY");
            return List.of(new DeviceEvent(device, id, EventType.HX_VERIFY, time, false, json.createObjectNode().put("challengeDigest", digest), true));
        }
        Instant sent = timestamp(root.path("utcTs"));
        ObjectNode data = json.createObjectNode();
        EventType kind;
        Instant at = sent;
        boolean historical = false;
        if (captureAck || "capReport".equals(command)) {
            String request = captureAck ? id : root.path("whichMsg").asText("");
            if (!request.matches("[0-9]{13}[0-9A-Za-z]{7}")) throw new ProtocolException("INVALID_CAPTURE_ID");
            data.put("cmd",command).put("whichMsg",request);
            for (String field : List.of("status","pic","picLen","picPath"))
                if (root.hasNonNull(field)) data.set(field,root.get(field));
            return List.of(new DeviceEvent(device,id,EventType.IMAGE_UPLOAD,at,false,data,true));
        }
        if (reply) {
            if (!root.path("status").isTextual() || root.path("status").asText().isBlank())
                throw new ProtocolException("INVALID_REPLY");
            for (String key : List.of("cmd","status","action","appVer","mqttVer","supportTts")) {
                if (root.hasNonNull(key)) data.set(key, root.get(key));
            }
            return List.of(new DeviceEvent(device, id, EventType.COMMAND_REPLY, at, false, data, true));
        }
        switch (command) {
            case "devVerInfo" -> {
                kind = EventType.DEVICE_ONLINE;
                data.put("mqttVer", root.path("mqttVer").asText()).put("appVer", root.path("appVer").asText());
            }
            case "rs485DataPut" -> {
                var content = root.path("content");
                int channel = content.path("chnNum").asInt();
                String hex = content.path("data").asText("");
                if ((channel != 1 && channel != 2) || !"hex2string".equals(content.path("dataType").asText())
                        || !hex.matches("(?i)([a-f0-9]{2}){1,255}")) throw new ProtocolException("INVALID_RS485");
                kind = EventType.RS485_INPUT;
                data.put("channel",channel).put("data",hex);
                if (device.hasS100()) S100Protocol.readAck(hex, data);
            }
            case "heartbeat" -> kind = EventType.HEARTBEAT;
            case "plateResult" -> {
                kind = EventType.PLATE_RECOGNITION;
                JsonNode content = root.path("content");
                // DeviceContext.direction comes from the bound lane, including observation-only events.
                data.put("reportedDirection", content.path("inOut").asText(""));
                String mode = content.path("type").asText("");
                if (!mode.isEmpty() && !"online".equals(mode) && !"offline".equals(mode)) {
                    throw new ProtocolException("INVALID_RESULT_TYPE");
                }
                at = timestamp(content.path("triggerTime"));
                historical = "offline".equals(mode) || at.isBefore(Instant.now().minusSeconds(25));
                if (content.has("encrypt_verify") && !content.path("encrypt_verify").asBoolean(false)) {
                    throw new ProtocolException("VERIFY_FAILED");
                }
                String number = content.path("plateNum").textValue();
                if (number == null) throw new ProtocolException("INVALID_PLATE");
                number = number.replaceAll("[\\s　]+", "");
                if (List.of("无牌车","无牌","无车牌").contains(number)) data.put("noPlate", true);
                else if (number.matches("[\\p{L}\\p{N}-]{2,24}")) data.put("plateNo", number);
                else throw new ProtocolException("INVALID_PLATE");
                data.put("plateColor", content.path("plateColor").asText(""));
                for (String field : List.of("fullPic", "platePic")) {
                    if (content.hasNonNull(field) && !content.path(field).asText().isEmpty()) {
                        data.set(field, content.get(field));
                        if (content.has(field + "Len")) data.set(field + "Len", content.get(field + "Len"));
                    }
                }
                if (content.hasNonNull("fullPicPath") || content.hasNonNull("platePicPath")) {
                    data.put("externalPictures", true);
                    for (String field : List.of("fullPicPath", "platePicPath")) {
                        String path = content.path(field).asText("");
                        if (!path.isBlank() && path.length() <= 1024) data.put(field, path);
                    }
                }
            }
            default -> throw new ProtocolException("UNSUPPORTED_CMD");
        }
        String trigger = root.at("/content/triggerType").asText();
        boolean livePlate = kind == EventType.PLATE_RECOGNITION && !historical
                && (data.hasNonNull("plateNo") || data.has("noPlate")) && "online".equals(root.at("/content/type").asText())
                && ("video".equals(trigger) || (data.has("noPlate") && "swtrigger".equals(trigger)))
                && !at.isAfter(Instant.now().plusSeconds(3));
        if (livePlate && data.has("noPlate")) data.put("scanEligible",true);
        if (livePlate && data.has("plateNo")) data.put("plateDisplayEligible", true); 
        return List.of(new DeviceEvent(device, id, kind, at, historical, data, !(livePlate && data.has("plateNo") && device.liveGate())));
    }

    private static Instant timestamp(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 946684800L
                || value.longValue() > Instant.now().getEpochSecond() + 30) {
            throw new ProtocolException("INVALID_EVENT_TIME");
        }
        return Instant.ofEpochSecond(value.longValue());
    }
}
