package cn.iocoder.yudao.module.parkingdevice.mqtt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BrokerSettingsTest {
    private final BrokerSettings current = new BrokerSettings("tcp://mosquitto:1883", "platform", "hidden", "client", 30);

    @Test void retainOnlyForSameIdentity() {
        var edit = new BrokerSettings(current.url(), "platform", "", "new-id", 60);
        assertEquals("hidden", edit.resolve(current, false).password());
        assertFalse(current.toString().contains("hidden"));
        assertThrows(IllegalArgumentException.class, () ->
            new BrokerSettings("tcp://another:1883", "platform", "", "id", 30).resolve(current, false));
        assertThrows(IllegalArgumentException.class, () ->
            new BrokerSettings(current.url(), "other", "", "id", 30).resolve(current, false));
    }

    @Test void validateBroker() {
        assertThrows(IllegalArgumentException.class, () -> current.resolve(current, true));
        for (String url : new String[]{"ssl://user@host:8883", "tcp://host:0", "tcp://host:1883/topic",
                "http://host:80", "tcp://host", "tcp://host:70000"}) {
            assertThrows(IllegalArgumentException.class, () ->
                new BrokerSettings(url, "platform", "test", "id", 30).resolve(current, false));
        }
        assertTrue(new BrokerSettings("ssl://host:8883", "platform", "test", "id", 30)
                .resolve(current, true).options(false).isHttpsHostnameVerificationEnabled());
    }
}
