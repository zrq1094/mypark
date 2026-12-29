package cn.iocoder.yudao.module.parkingdevice.mqtt;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Optional;

@Component
public class BrokerStore {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final SecretKeySpec key;

    public BrokerStore(JdbcTemplate db, ObjectMapper json,
            @Value("${MR_MQTT_CONFIG_KEY:${mr.mqtt.password:}}") String secret) throws Exception {
        this.db = db;
        this.json = json;
        key = new SecretKeySpec(MessageDigest.getInstance("SHA-256")
                .digest(("mr-parking/broker/v1/" + secret).getBytes(StandardCharsets.UTF_8)), "AES");
    }

    Optional<BrokerSettings> load() {
        var rows = db.queryForList("SELECT encrypted_settings FROM park_platform_mqtt WHERE id=1", byte[].class);
        if (rows.isEmpty()) return Optional.empty();
        try {
            byte[] bytes = rows.getFirst();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, bytes, 0, 12));
            return Optional.of(json.readValue(cipher.doFinal(bytes, 12, bytes.length - 12), BrokerSettings.class));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot decrypt MQTT configuration. Check MR_MQTT_CONFIG_KEY.");
        }
    }

    void save(BrokerSettings settings) {
        byte[] encrypted;
        try {
            byte[] nonce = new byte[12];
            new SecureRandom().nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            byte[] data = cipher.doFinal(json.writeValueAsBytes(settings));
            encrypted = ByteBuffer.allocate(12 + data.length).put(nonce).put(data).array();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot encrypt MQTT configuration");
        }
        db.update("INSERT INTO park_platform_mqtt(id,encrypted_settings) VALUES(1,?) "
                + "ON DUPLICATE KEY UPDATE encrypted_settings=?", encrypted, encrypted);
    }

    void reset() {
        db.update("DELETE FROM park_platform_mqtt WHERE id=1");
    }
}
