package cn.iocoder.yudao.module.parkingdevice.driver.vz;

import cn.iocoder.yudao.module.parkingdevice.core.capability.DeviceCapability;
import cn.iocoder.yudao.module.parkingdevice.core.driver.DeviceDriver;
import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.time.Instant;
import java.util.*;

@Component
public class VzDriver implements DeviceDriver {
    private final ObjectMapper json;

    public VzDriver(ObjectMapper json) { this.json = json; }

    @Override public String getBrand() { return "VZ"; }
    @Override public boolean supports(DeviceContext device) {
        return getBrand().equals(device.brand()) && "1.0".equals(device.protocolVersion());
    }
    @Override public Set<DeviceCapability> getCapabilities(DeviceContext device) {
        if (device.hasDisplayBoard()) return Set.of(DeviceCapability.HEARTBEAT, DeviceCapability.PLATE_RECOGNITION,
                DeviceCapability.LED_DISPLAY, DeviceCapability.VOICE);
        return Set.of(DeviceCapability.HEARTBEAT, DeviceCapability.PLATE_RECOGNITION);
    }
    @Override public EncodedCommand encode(DeviceContext device, DeviceCommand command) {
        throw new ProtocolException("NOT_SUPPORTED");
    }

    @Override public List<DeviceEvent> decode(DeviceContext device, String topic, byte[] payload) {
        String prefix = "device/" + device.deviceSn() + "/message/up/";
        boolean reply = topic.startsWith("device/" + device.deviceSn() + "/message/down/") && topic.endsWith("/reply");
        boolean heartbeat = topic.equals("$/" + prefix + "keep_alive");
        boolean offline = topic.equals(prefix + "ivs_result_offline");
        if (!reply && !heartbeat && !offline && !topic.equals(prefix + "ivs_result"))
            throw new ProtocolException("UNEXPECTED_TOPIC");
        JsonNode root;
        try {
            root = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(payload);
        } catch (IOException e) {
            throw new ProtocolException("INVALID_JSON");
        }
        if (root == null || !device.deviceSn().equals(root.path("sn").textValue()))
            throw new ProtocolException("IDENTITY_MISMATCH");
        String name = root.path("name").asText("");
        if (!"1.0".equals(root.path("version").textValue())
                || !name.matches("[a-z_]+")
                || !(topic.endsWith("/" + name + (reply ? "/reply" : "")) || offline && "ivs_result".equals(name)))
            throw new ProtocolException("INVALID_ENVELOPE");
        String id = root.path("id").asText("");
        if (!root.path("id").isTextual() || !id.matches("[A-Za-z0-9_-]{1,64}"))
            throw new ProtocolException("INVALID_MSG_ID");
        Instant sent = time(root.path("timestamp"));
        var data = json.createObjectNode();
        Instant cutoff = Instant.now().minusSeconds(25);
        if (reply) {
            if (!topic.equals("device/" + device.deviceSn() + "/message/down/" + name + "/reply")
                    || !root.path("code").isInt()) throw new ProtocolException("INVALID_REPLY");
            int code = root.path("code").intValue();
            boolean ok = code == 200 && root.at("/payload/body/state_code").asInt(200) == 200;
            if (ok && "get_device_timestamp".equals(name)) {
                Instant clock = time(root.at("/payload/timestamp"));
                ok = !clock.isBefore(cutoff) && !clock.isAfter(Instant.now().plusSeconds(3));
            }
            data.put("cmd",name).put("status",ok ? "ok" : "failed").put("code",code);
            return List.of(new DeviceEvent(device,id,EventType.COMMAND_REPLY,sent,false,data,true));
        }
        if (heartbeat) {
            Instant at = time(root.at("/payload/body/timestamp"));
            return List.of(new DeviceEvent(device, id, EventType.HEARTBEAT, at,
                    sent.isBefore(cutoff) || at.isBefore(cutoff), data, true));
        }
        var alarm = root.at("/payload/AlarmInfoPlate");
        if (alarm.has("serialno") && !device.deviceSn().equals(alarm.path("serialno").textValue()))
            throw new ProtocolException("IDENTITY_MISMATCH");
        var plate = alarm.at("/result/PlateResult");
        Instant at = time(plate.at("/timeStamp/Timeval/sec"));
        boolean history = offline || plate.path("isoffline").asInt(1) != 0
                || at.isBefore(cutoff) || sent.isBefore(cutoff);
        if (plate.path("is_encrypted").asInt(0) != 0 || !plate.path("license").isTextual())
            throw new ProtocolException("INVALID_PLATE");
        String number = decodePlate(plate.path("license").textValue());
        if (number.isEmpty() || number.equals("无牌车") || number.equals("无车牌") || number.equals("无牌"))
            data.put("noPlate", true);
        else data.put("plateNo", number);
        String color = plate.path("colorType").asText("");
        if (!color.isBlank() && color.length() <= 16) data.put("plateColor",color);
        data.put("triggerType", plate.path("triggerType").asInt(-1));
        for (String size : List.of("full", "small")) {
            String image = plate.path(size + "_image_content").textValue();
            if (image != null && !image.isBlank()) data.put(size.equals("full") ? "fullPic" : "platePic", image);
        }
        // SDK trigger (4) may offer a no-plate scan, never direct release.
        int trigger = plate.path("triggerType").asInt(-1);
        boolean live = device.liveGate() && !history && (data.hasNonNull("plateNo") || data.has("noPlate"))
                && plate.path("isoffline").isInt() && plate.path("triggerType").isInt()
                && root.at("/payload/data_type").asInt(0) == 0
                && (trigger == 1 || trigger == 8 || trigger == 67 || (trigger == 4 && data.has("noPlate")))
                && plate.path("is_fake_plate").asInt(0) == 0 && !at.isAfter(Instant.now().plusSeconds(3));
        if (live && data.has("noPlate") && trigger != 67) data.put("scanEligible",true);
        live = live && data.hasNonNull("plateNo");
        if (live && trigger == 67)
            return List.of(new DeviceEvent(device,id,EventType.PASSAGE_CONFIRMED,at,false,data,false));
        return List.of(new DeviceEvent(device, id, history ? EventType.HISTORY_RECORD : EventType.PLATE_RECOGNITION,
                at, history, data, !live));
    }

    private static Instant time(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 946684800L
                || value.longValue() > Instant.now().getEpochSecond() + 30)
            throw new ProtocolException("INVALID_EVENT_TIME");
        return Instant.ofEpochSecond(value.longValue());
    }

    private static String decodePlate(String encoded) {
        if (encoded.length() > 128) throw new ProtocolException("INVALID_PLATE");
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            throw new ProtocolException("INVALID_PLATE");
        }
        // The v1.26.4 example uses UTF-8 while the field table specifies GBK.
        for (Charset charset : List.of(StandardCharsets.UTF_8, Charset.forName("GBK"))) {
            try {
                String value = charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().replaceAll("[\\s　]+", "");
                if (value.isEmpty() || value.matches("[\\p{L}\\p{N}-]{2,24}")) return value;
            } catch (CharacterCodingException ignored) {
                // Try the other documented encoding.
            }
        }
        throw new ProtocolException("INVALID_PLATE");
    }
}
