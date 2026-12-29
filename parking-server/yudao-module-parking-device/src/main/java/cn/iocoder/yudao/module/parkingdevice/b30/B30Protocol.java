package cn.iocoder.yudao.module.parkingdevice.b30;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static java.nio.charset.StandardCharsets.UTF_8;

final class B30Protocol {
    private final ObjectMapper json;

    B30Protocol(ObjectMapper json) {
        this.json = json;
    }

    byte[] request(String parkKey, String appId, String secret, String timestamp, String nonce,
                   String requestId, String route, JsonNode data) throws JsonProcessingException {
        ObjectNode request = json.createObjectNode()
                .put("ParkKey", parkKey)
                .put("AppId", appId)
                .put("TimeStamp", timestamp)
                .put("Nonce", nonce)
                .put("Sign", sign(parkKey, appId, secret, timestamp, nonce, data))
                .put("Route", route)
                .put("RequestId", requestId);
        request.set("Data", data);
        return json.writeValueAsBytes(request);
    }

    String sign(String parkKey, String appId, String secret, String timestamp, String nonce, JsonNode data) {
        try {
            String digest = "";
            if (data != null && !data.isNull()) {
                byte[] canonical = canonical(data, 0).toLowerCase(Locale.ROOT).getBytes(UTF_8);
                digest = HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(canonical));
            }
            String fields = "AppId=" + appId + "&Data=" + digest + "&ParkKey=" + parkKey
                    + "&TimeStamp=" + timestamp + "&Nonce=" + nonce;
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
            byte[] signature = hmac.doFinal(fields.toLowerCase(Locale.ROOT).getBytes(UTF_8));
            return Base64.getEncoder().encodeToString(signature).toLowerCase(Locale.ROOT);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to sign B30 request", exception);
        }
    }

    private String canonical(JsonNode node, int depth) {
        if (depth > 16) {
            throw new IllegalArgumentException("B30 request data is nested too deeply");
        }
        if (node.isArray()) {
            var entries = new ArrayList<String>();
            node.forEach(value -> entries.add(canonical(value, depth + 1)));
            entries.sort(String::compareTo);
            return String.join("&", entries);
        }
        if (node.isObject()) {
            return node.properties().stream()
                    .filter(entry -> !entry.getValue().isNull())
                    .sorted(Map.Entry.comparingByKey())
                    .map(entry -> entry.getKey() + "=" + canonical(entry.getValue(), depth + 1))
                    .collect(Collectors.joining("&"));
        }
        return node.asText("");
    }

    B30MqttClient.Reply reply(byte[] payload) throws IOException {
        JsonNode reply = json.readTree(payload);
        if (reply == null || !reply.isObject()) {
            throw new IllegalArgumentException("Invalid B30 reply envelope");
        }
        JsonNode id = reply.path("ResultId");
        JsonNode code = reply.path("ResultCode");
        if (!id.isTextual() || id.asText().isBlank() || !code.isIntegralNumber() || !code.canConvertToInt()) {
            throw new IllegalArgumentException("B30 reply requires ResultId and ResultCode");
        }
        return new B30MqttClient.Reply(id.asText(), code.intValue(), reply.path("ResultMsg").asText(null), reply.get("Data"));
    }
}
