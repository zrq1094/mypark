package cn.iocoder.yudao.module.parkingdevice.mqtt;

import cn.iocoder.yudao.module.parkingdevice.core.model.EncodedCommand;
import cn.iocoder.yudao.module.parkingdevice.handler.DeviceInbox;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@DependsOnDatabaseInitialization
public class MqttTransport {
    private static final Logger LOG = LoggerFactory.getLogger(MqttTransport.class);
    private static final String[] SUBSCRIPTIONS = {"parking/+/up/+", "/device/+/update",
            "$/device/+/message/up/keep_alive", "device/+/message/up/ivs_result", "device/+/message/up/ivs_result_offline",
            "device/+/message/down/+/reply"};
    private final java.util.concurrent.Semaphore buffer = new java.util.concurrent.Semaphore(32 * 1024 * 1024);
    private final DeviceInbox inbox;
    private final BrokerStore store;
    private final BrokerSettings defaults;
    private final boolean requireTls;
    private BrokerSettings active;
    private boolean custom;
    private volatile MqttAsyncClient client;
    private volatile boolean subscribed;
    private final AtomicBoolean reconnect = new AtomicBoolean();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), runnable -> new Thread(runnable, "parking-mqtt-inbound"));

    public MqttTransport(DeviceInbox inbox, BrokerStore store, @Value("${mr.mqtt.url}") String url,
            @Value("${mr.mqtt.password:}") String password, @Value("${mr.mqtt.enabled:true}") boolean enabled,
            @Value("${mr.environment:prod}") String environment,
            @Value("${mr.mqtt.client-id:mr-parking-platform}") String clientId) throws MqttException {
        this.inbox = inbox;
        this.store = store;
        requireTls = !("dev".equals(environment) || "test".equals(environment));
        defaults = new BrokerSettings(url, "platform", password, clientId, 30);
        active = defaults;
        if (!enabled) return;
        defaults.resolve(defaults, requireTls);
        var saved = store.load();
        custom = saved.isPresent();
        active = saved.orElse(defaults).resolve(defaults, requireTls);
        client = create(active);
    }

    public record State(String url, String username, String clientId, int keepAlive, boolean enabled,
                        boolean connected, boolean custom, boolean requireTls) {}

    public synchronized State state() {
        return new State(active.url(), active.username(), active.clientId(), active.keepAlive(),
                client != null, isConnected(), custom, requireTls);
    }

    public synchronized long test(BrokerSettings input) throws MqttException {
        if (client == null) throw new IllegalArgumentException("服务端未启用 MQTT");
        BrokerSettings settings = input.resolve(active, requireTls);
        long start = System.nanoTime();
        var probe = new MqttAsyncClient(settings.url(), MqttAsyncClient.generateClientId(), new MemoryPersistence());
        try {
            probe.connect(settings.options(true)).waitForCompletion(5000);
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        } finally {
            close(probe);
        }
    }

    public synchronized State apply(BrokerSettings input, boolean reset) throws MqttException {
        BrokerSettings next = reset ? defaults : input.resolve(active, requireTls);
        test(next);
        if (!worker.getQueue().isEmpty() || worker.getActiveCount() != 0) {
            throw new IllegalArgumentException("正在处理设备消息，请稍后重试");
        }
        BrokerSettings previous = active;
        var replacement = create(next);
        var old = client;
        client = replacement;
        subscribed = false;
        close(old);
        try {
            connect(next);
            if (reset) store.reset();
            else store.save(next);
            active = next;
            custom = !reset;
            return state();
        } catch (RuntimeException | MqttException failure) {
            close(replacement);
            subscribed = false;
            client = create(previous);
            ensureConnected();
            throw failure;
        }
    }

    private MqttAsyncClient create(BrokerSettings settings) throws MqttException {
        var source = new MqttAsyncClient(settings.url(), settings.clientId(), new MemoryPersistence());
        source.setManualAcks(true);
        source.setCallback(new MqttCallback() {
            @Override public void connectionLost(Throwable cause) {
                if (source == client) subscribed = false;
                LOG.warn("Parking MQTT connection lost.");
            }

            @Override public void messageArrived(String topic, MqttMessage message) {
                if (source != client) return;
                if (message.isRetained()) {
                    acknowledge(source, message);
                    return;
                }
                byte[] payload = message.getPayload();
                if (payload.length > 6 * 1024 * 1024) {
                    acknowledge(source, message);
                    return;
                }
                if (!buffer.tryAcquire(payload.length)) {
                    reconnect.set(true);
                    return;
                }
                try {
                    worker.execute(() -> {
                        try { receive(source, topic, message, payload); }
                        finally { buffer.release(payload.length); }
                    });
                } catch (RejectedExecutionException exception) {
                    buffer.release(payload.length);
                    reconnect.set(true);
                }
            }

            @Override public void deliveryComplete(IMqttDeliveryToken token) {
                // Device execution is confirmed by the separate reply topic.
            }
        });
        return source;
    }

    private void connect(BrokerSettings settings) throws MqttException {
        client.connect(settings.options(false)).waitForCompletion(5000);
        int[] qos = new int[SUBSCRIPTIONS.length];
        java.util.Arrays.fill(qos, 1);
        var token = client.subscribe(SUBSCRIPTIONS, qos);
        token.waitForCompletion(5000);
        if (!java.util.Arrays.equals(token.getGrantedQos(), qos)) {
            throw new MqttException(MqttException.REASON_CODE_SUBSCRIBE_FAILED);
        }
        // Older brokers may not yet grant the optional Qianyi topics.
        try {
            var qy = client.subscribe(new String[]{"/serverAll", "aiot/plate/+", "/+/+/user/update", "/+/user/update"}, new int[]{1, 1, 1, 1});
            qy.waitForCompletion(5000);
            if (java.util.Arrays.stream(qy.getGrantedQos()).anyMatch(value -> value > 2)) {
                LOG.warn("Qianyi MQTT subscription denied. Check broker ACL.");
            }
        } catch (MqttException ex) {
            if (!client.isConnected()) throw ex;
            LOG.warn("Qianyi MQTT subscription failed: {}", ex.getReasonCode());
        }
        subscribed = true;
        LOG.info("Parking MQTT subscription active.");
    }

    @Scheduled(fixedDelay = 2500, initialDelay = 500)
    public synchronized void ensureConnected() {
        if (client == null) return;
        try {
            if ((reconnect.getAndSet(false) || !subscribed) && client.isConnected()) {
                subscribed = false;
                client.disconnectForcibly(0, 500, false);
            }
            if (!client.isConnected() && worker.getQueue().isEmpty() && worker.getActiveCount() == 0) {
                subscribed = false;
                connect(active);
            }
        } catch (MqttException exception) {
            LOG.warn("Parking MQTT unavailable, reason code {}", exception.getReasonCode());
        }
    }

    public boolean isConnected() {
        var current = client;
        return subscribed && current != null && current.isConnected();
    }

    // Physical actions must not be queued for MQTT redelivery on reconnect.
    public synchronized void publishOnce(EncodedCommand command, long expiresAt) throws MqttException {
        if (!isConnected() || System.currentTimeMillis() >= expiresAt) {
            throw new MqttException(MqttException.REASON_CODE_CLIENT_NOT_CONNECTED);
        }
        client.publish(command.topic(), command.payload(), 0, false).waitForCompletion(1500);
    }

    public synchronized void publish(EncodedCommand command) throws MqttException {
        if (!isConnected()) {
            throw new MqttException(MqttException.REASON_CODE_CLIENT_NOT_CONNECTED);
        }
        client.publish(command.topic(), command.payload(), 1, false).waitForCompletion(1200);
    }

    private void receive(MqttAsyncClient source, String topic, MqttMessage message, byte[] payload) {
        if (source != client) return;
        try {
            EncodedCommand reply = inbox.receive(topic, message.getQos(), payload);
            if (reply != null && source == client) {
                source.publish(reply.topic(), reply.payload(), 1, false).waitForCompletion(1500);
                if (reply.topic().startsWith("/device/") && new String(payload, 0, Math.min(payload.length, 1024),
                        java.nio.charset.StandardCharsets.UTF_8).contains("\"encryptVerify\"")) {
                    LOG.info("Parking MQTT verification response acknowledged for {}", reply.topic());
                }
            }
            acknowledge(source, message);
        } catch (RuntimeException | MqttException exception) {
            if (message.getQos() == 0) {
                LOG.error("Parking MQTT QoS 0 processing failed; no broker redelivery.", exception);
                return;
            }
            LOG.error("Parking MQTT transaction failed; waiting for broker redelivery.", exception);
            if (source == client) reconnect.set(true);
        }
    }

    private void acknowledge(MqttAsyncClient source, MqttMessage message) {
        if (message.getQos() == 0) return;
        try {
            source.messageArrivedComplete(message.getId(), message.getQos());
        } catch (MqttException exception) {
            if (source == client) reconnect.set(true);
        }
    }

    @PreDestroy
    synchronized void stop() {
        worker.shutdownNow();
        if (client != null) close(client);
        client = null;
    }

    private static void close(MqttAsyncClient source) {
        try {
            source.disconnectForcibly(0, 500, source.isConnected());
        } catch (MqttException ignored) {
            // Also close clients whose connection attempt failed.
        }
        try {
            source.close(true);
        } catch (MqttException exception) {
            LOG.warn("Parking MQTT close returned {}", exception.getReasonCode());
        }
    }
}
