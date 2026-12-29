package cn.iocoder.yudao.module.parkingdevice.b30;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("mr.b30")
public record B30Properties(boolean enabled, String brokerUrl, String username, String password, long tenantId,
                            long projectId, String parkKey, String appId, String appSecret,
                            String requestTopic, String responseTopic) {

    @Override
    public String toString() {
        return "B30Properties[enabled=" + enabled + ", tenantId=" + tenantId + ", projectId=" + projectId + "]";
    }
}
