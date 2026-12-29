package cn.iocoder.yudao.module.parkingdevice.b30;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttCallback;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.MqttTopic;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@EnableConfigurationProperties(B30Properties.class)
public class B30MqttClient {
    private static final Logger LOG = LoggerFactory.getLogger(B30MqttClient.class);
    private static final int MQTT_QOS = 1;
    private static final int MAX_REQUEST_BYTES = 32 * 1024;
    private static final int MAX_REPLY_BYTES = 4 * 1024 * 1024;
    private final B30Properties settings;
    private final B30Protocol protocol;
    private final MqttAsyncClient client;
    private final MqttConnectOptions options = new MqttConnectOptions();
    private final Semaphore capacity = new Semaphore(16);
    private final ConcurrentHashMap<String, CompletableFuture<Reply>> pending = new ConcurrentHashMap<>();
    private volatile boolean subscribed;
    private boolean closed;

    public B30MqttClient(ObjectMapper json, B30Properties settings) throws MqttException {
        this.settings = settings;
        this.protocol = new B30Protocol(json);
        if (!settings.enabled()) {
            client = null;
            return;
        }
        validateSettings();
        options.setUserName(settings.username());
        options.setPassword(settings.password().toCharArray());
        options.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
        options.setCleanSession(true);
        options.setKeepAliveInterval(30);
        options.setConnectionTimeout(4);
        options.setHttpsHostnameVerificationEnabled(true);
        client = new MqttAsyncClient(settings.brokerUrl(), "mr-b30-" + UUID.randomUUID(), new MemoryPersistence());
        client.setCallback(new MqttCallback() {
            @Override
            public void connectionLost(Throwable cause) {
                subscribed = false;
                failPending(new IOException("B30 MQTT connection lost", cause));
            }

            @Override
            public void messageArrived(String topic, MqttMessage message) {
                receive(topic, message);
            }

            @Override
            public void deliveryComplete(IMqttDeliveryToken token) {
                // A broker ACK does not complete a B30 API request.
            }
        });
    }

    public Reply request(String route, JsonNode data) throws IOException, MqttException, TimeoutException, InterruptedException {
        if (!capacity.tryAcquire()) {
            throw new IOException("B30 MQTT request limit reached");
        }
        String requestId = UUID.randomUUID().toString();
        CompletableFuture<Reply> result = new CompletableFuture<>();
        try {
            ensureSubscribed();
            byte[] payload = protocol.request(settings.parkKey(), settings.appId(), settings.appSecret(),
                    Long.toString(System.currentTimeMillis()), UUID.randomUUID().toString(), requestId, route, data);
            if (payload.length > MAX_REQUEST_BYTES) {
                throw new IllegalArgumentException("B30 request exceeds the message size limit");
            }
            pending.put(requestId, result);
            client.publish(settings.requestTopic(), payload, MQTT_QOS, false).waitForCompletion(2000);
            return result.get(6, TimeUnit.SECONDS);
        } catch (ExecutionException exception) {
            throw new IOException("B30 MQTT request interrupted by disconnect", exception.getCause());
        } finally {
            pending.remove(requestId, result);
            capacity.release();
        }
    }

    private synchronized void ensureSubscribed() throws MqttException, IOException {
        if (client == null || closed) {
            throw new IOException("B30 MQTT integration is unavailable");
        }
        if (!client.isConnected()) {
            subscribed = false;
            client.connect(options).waitForCompletion(5000);
        }
        if (!subscribed) {
            var token = client.subscribe(settings.responseTopic(), MQTT_QOS);
            token.waitForCompletion(3000);
            int[] granted = token.getGrantedQos();
            if (granted.length != 1 || granted[0] > MQTT_QOS) {
                throw new IOException("B30 MQTT response topic subscription denied");
            }
            subscribed = true;
        }
    }

    private void receive(String topic, MqttMessage message) {
        if (!settings.responseTopic().equals(topic) || message.isRetained()
                || message.getPayload().length > MAX_REPLY_BYTES) {
            return;
        }
        try {
            Reply reply = protocol.reply(message.getPayload());
            CompletableFuture<Reply> result = pending.get(reply.resultId());
            if (result != null) {
                result.complete(reply);
            }
        } catch (IOException | IllegalArgumentException exception) {
            LOG.debug("Dropped an invalid B30 MQTT response.");
        }
    }

    private void failPending(IOException failure) {
        pending.values().forEach(result -> result.completeExceptionally(failure));
    }

    private void validateSettings() {
        if (settings.tenantId() <= 0 || settings.projectId() <= 0 || blank(settings.brokerUrl())
                || blank(settings.username()) || blank(settings.password()) || blank(settings.parkKey())
                || blank(settings.appId()) || blank(settings.appSecret())
                || blank(settings.requestTopic()) || blank(settings.responseTopic())) {
            throw new IllegalArgumentException("B30 MQTT requires broker, credentials, project binding and both topics.");
        }
        URI url = URI.create(settings.brokerUrl());
        if (!"ssl".equals(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null
                || !url.getPath().isEmpty() || url.getQuery() != null || url.getFragment() != null) {
            throw new IllegalArgumentException("B30 MQTT requires an ssl://host:port broker URL.");
        }
        MqttTopic.validate(settings.requestTopic(), false);
        MqttTopic.validate(settings.responseTopic(), false);
        if (settings.requestTopic().equals(settings.responseTopic())) {
            throw new IllegalArgumentException("B30 MQTT request and response topics must be distinct.");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    @PreDestroy
    synchronized void close() {
        closed = true;
        failPending(new IOException("B30 MQTT client stopped"));
        if (client == null) {
            return;
        }
        try {
            if (client.isConnected()) {
                client.disconnectForcibly(0, 500);
            }
            client.close();
        } catch (MqttException exception) {
            LOG.warn("B30 MQTT close returned reason code {}", exception.getReasonCode());
        }
    }

    public record Reply(String resultId, int resultCode, String resultMsg, JsonNode data) {}
}
