package cn.iocoder.yudao.module.parkingdevice.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Locale;

@Component
public class MessageRedactor {
    private final ObjectMapper json;

    public MessageRedactor(ObjectMapper json) {
        this.json = json;
    }

    public String clean(byte[] payload) {
        try {
            String sanitized = clean(json.readTree(payload)).toString();
            return sanitized.length() <= 32_768 ? sanitized : "{\"truncated\":true}";
        } catch (IOException exception) {
            return "{\"invalidJson\":true}";
        }
    }

    public JsonNode clean(JsonNode value) {
        if (value == null) {
            return json.nullNode();
        }
        if (value.isObject()) {
            ObjectNode result = json.createObjectNode();
            value.fields().forEachRemaining(field -> {
                String key = field.getKey().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
                if (key.contains("pass") || key.contains("secret") || key.contains("token")
                        || key.contains("image") || key.contains("authorization") || key.contains("accesskey")
                        || key.equals("fullpic") || key.equals("platepic") || key.equals("encplatenum")
                        || key.equals("signstr") || key.equals("tmpstr") || key.equals("pic") || key.equals("key") || key.equals("base64")) {
                    result.put(field.getKey(), "[REDACTED]");
                } else {
                    result.set(field.getKey(), clean(field.getValue()));
                }
            });
            return result;
        }
        if (value.isArray()) {
            var result = json.createArrayNode();
            value.forEach(item -> result.add(clean(item)));
            return result;
        }
        if (value.isTextual() && value.textValue().length() > 1024) {
            return json.getNodeFactory().textNode("[REDACTED]");
        }
        return value;
    }
}
