package cn.iocoder.yudao.module.parkingdevice.mqtt;

import java.net.URI;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;

public record BrokerSettings(String url, String username, String password, String clientId, int keepAlive) {
    @Override public String toString() { return "BrokerSettings[redacted]"; }

    public BrokerSettings resolve(BrokerSettings active, boolean requireTls) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("服务器地址格式不正确");
        }
        if (url == null || url.length() > 300 || uri.getHost() == null || uri.getPort() < 1
                || uri.getPort() > 65535 || uri.getRawUserInfo() != null || !uri.getRawPath().isEmpty()
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !("ssl".equals(uri.getScheme()) || "tcp".equals(uri.getScheme()))) {
            throw new IllegalArgumentException("地址格式应为 tcp://主机:端口 或 ssl://主机:端口");
        }
        if (requireTls && !"ssl".equals(uri.getScheme())) {
            throw new IllegalArgumentException("当前环境仅允许 ssl:// 连接");
        }
        if (username == null || username.isBlank() || username.length() > 128
                || clientId == null || !clientId.matches("[a-zA-Z0-9_.:-]{1,128}") || keepAlive < 10 || keepAlive > 600) {
            throw new IllegalArgumentException("请检查用户名、客户端 ID 和心跳间隔（10 至 600 秒）");
        }
        String secret = password;
        if (secret == null || secret.isEmpty()) {
            if (!url.equals(active.url) || !username.equals(active.username)) {
                throw new IllegalArgumentException("更换服务器或用户名后请重新输入密码");
            }
            secret = active.password;
        }
        if (secret == null || secret.isBlank() || secret.length() > 256) {
            throw new IllegalArgumentException("请输入有效的 MQTT 密码");
        }
        return new BrokerSettings(url, username, secret, clientId, keepAlive);
    }

    MqttConnectOptions options(boolean temporary) {
        var options = new MqttConnectOptions();
        options.setUserName(username);
        options.setPassword(password.toCharArray());
        options.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
        options.setCleanSession(temporary);
        options.setMaxInflight(50);
        options.setKeepAliveInterval(keepAlive);
        options.setConnectionTimeout(4);
        options.setHttpsHostnameVerificationEnabled(true);
        return options;
    }
}
