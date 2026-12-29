package cn.iocoder.yudao.module.parkingdevice.driver.huaxia;

import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import static java.nio.charset.StandardCharsets.UTF_8;

@Component
public class CameraSecrets {
    private final JdbcClient db;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public CameraSecrets(JdbcClient db, @Value("${MR_MQTT_CONFIG_KEY:${mr.mqtt.password:}}") String master)
            throws GeneralSecurityException {
        this.db = db;
        key = master.isBlank() ? null : new SecretKeySpec(MessageDigest.getInstance("SHA-256")
                .digest(("mr-parking/hx/v1/" + master).getBytes(UTF_8)), "AES");
    }

    private Cipher cipher(int mode, byte[] nonce, long tenant, long project, String serial)
            throws GeneralSecurityException {
        if (key == null) throw new IllegalStateException("缺少设备配置密钥");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce, 0, 12));
        cipher.updateAAD((tenant + "/" + project + "/" + serial).getBytes(UTF_8));
        return cipher;
    }

    public byte[] seal(long tenant, long project, String serial, String password) {
        try {
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            byte[] data = cipher(Cipher.ENCRYPT_MODE, nonce, tenant, project, serial).doFinal(password.getBytes(UTF_8));
            return ByteBuffer.allocate(12 + data.length).put(nonce).put(data).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("无法保存相机密码");
        }
    }

    String read(DeviceContext device) {
        byte[] value = db.sql("""
                SELECT camera_secret FROM park_device
                WHERE tenant_id=? AND project_id=? AND id=? AND code=? AND brand='HX'
                  AND deleted=0 AND enabled=1 AND camera_secret IS NOT NULL
                """).params(device.tenantId(), device.projectId(), device.id(), device.deviceSn())
                .query((rs, i) -> rs.getBytes(1)).optional().orElse(null);
        if (value == null || value.length == 0) return null;
        return open(value, device.tenantId(), device.projectId(), device.deviceSn());
    }

    public byte[] move(byte[] value, long tenant, long from, long to, String serial) {
        return rebind(value, tenant, from, serial, to, serial);
    }

    public byte[] rebind(byte[] value, long tenant, long from, String oldUid, long to, String newUid) {
        return seal(tenant, to, newUid, open(value, tenant, from, oldUid));
    }

    public byte[] sealOss(long tenant, String bucket, String credentials) {
        return seal(tenant, 0, "oss:" + bucket, credentials);
    }

    public String openOss(long tenant, String bucket, byte[] encrypted) {
        return open(encrypted, tenant, 0, "oss:" + bucket);
    }

    private String open(byte[] value, long tenant, long project, String serial) {
        if (value.length < 29) throw new IllegalStateException("无效的相机密码配置");
        try {
            return new String(cipher(Cipher.DECRYPT_MODE, value, tenant, project, serial)
                    .doFinal(value, 12, value.length - 12), UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("无法读取相机密码，请检查配置密钥");
        }
    }
}
