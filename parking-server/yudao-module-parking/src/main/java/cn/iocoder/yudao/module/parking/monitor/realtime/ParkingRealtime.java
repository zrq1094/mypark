package cn.iocoder.yudao.module.parking.monitor.realtime;

import cn.iocoder.yudao.framework.common.biz.system.oauth2.OAuth2TokenCommonApi;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.framework.websocket.core.listener.WebSocketMessageListener;
import cn.iocoder.yudao.framework.websocket.core.sender.WebSocketMessageSender;
import cn.iocoder.yudao.framework.websocket.core.util.WebSocketFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import cn.iocoder.yudao.module.parking.monitor.dal.OperationsRepository;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceEvent;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
public class ParkingRealtime implements WebSocketMessageListener<ParkingRealtime.SubscriptionRequest> {
    private final ProjectAccess access;
    private final PermissionApi permissions;
    private final OAuth2TokenCommonApi tokens;
    private final CatalogService catalog;
    private final OperationsRepository data;
    private final WebSocketMessageSender sender;
    private final Map<String, Subscription> subscribers = new ConcurrentHashMap<>();
    private final ArrayBlockingQueue<ParkingSignal> queue = new ArrayBlockingQueue<>(2048);

    @Override
    public String getType() {
        return "parking-subscribe";
    }

    @Override
    public void onMessage(WebSocketSession session, SubscriptionRequest request) {
        var user = WebSocketFrameworkUtils.getLoginUser(session);
        if (request == null || user == null || user.getTenantId() == null || user.getId() == null
                || !Objects.equals(user.getUserType(), UserTypeEnum.ADMIN.getValue()) || request.projectId() == null
                || request.projectId() <= 0 || session.getUri() == null) {
            denied(session);
            return;
        }
        String token = UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams().getFirst("token");
        var subscription = new Subscription(session, user.getTenantId(), user.getId(), request.projectId(),
                request.laneId(), request.debug(), token);
        if (!permitted(subscription) || (subscribers.size() >= 500 && !subscribers.containsKey(session.getId()))) {
            denied(session);
            return;
        }
        subscribers.put(session.getId(), subscription);
        sender.sendObject(session.getId(), "parking-subscription", Map.of("accepted", true, "projectId", request.projectId()));
    }

    @TransactionalEventListener
    public void deviceEvent(DeviceEvent event) {
        var device = event.device();
        queue.offer(new ParkingSignal("MQTT_MESSAGE_RECEIVED", device.tenantId(), device.projectId(), device.laneId(), true));
        if (event.historical()) {
            return;
        }
        String kind = switch (event.eventType()) {
            case DEVICE_ONLINE, DEVICE_OFFLINE, HEARTBEAT -> "DEVICE_STATUS_CHANGED";
            case PLATE_RECOGNITION -> "PLATE_RECOGNIZED";
            case COMMAND_REPLY -> "GATE_COMMAND_RESULT";
            case DEVICE_ALARM -> "DEVICE_ALARM";
            default -> null;
        };
        if (kind != null) {
            queue.offer(new ParkingSignal(kind, device.tenantId(), device.projectId(), device.laneId(), false));
        }
    }

    @TransactionalEventListener
    public void businessEvent(ParkingSignal event) {
        queue.offer(event);
    }

    @Scheduled(fixedDelay = 350)
    public void sendUpdates() {
        var ready = new ArrayList<ParkingSignal>();
        queue.drainTo(ready, 512);
        if (ready.isEmpty()) {
            return;
        }
        subscribers.values().forEach(subscription -> {
            String sessionId = subscription.session().getId();
            if (!subscription.session().isOpen()) {
                subscribers.remove(sessionId, subscription);
                return;
            }
            var filtered = ready.stream().filter(signal -> matches(subscription, signal)).distinct().toList();
            if (filtered.isEmpty()) {
                return;
            }
            if (!permitted(subscription)) {
                denied(subscription.session());
                return;
            }
            sender.sendObject(sessionId, "parking-update", filtered.stream()
                    .map(signal -> new Notice(signal.type(), signal.projectId(), signal.laneId())).toList());
        });
    }

    @Scheduled(fixedDelay = 30000)
    public void cleanup() {
        subscribers.values().removeIf(item -> !item.session().isOpen());
    }

    private boolean matches(Subscription subscription, ParkingSignal signal) {
        return subscription.tenantId() == signal.tenantId() && subscription.projectId() == signal.projectId()
                && subscription.debug() == signal.debug()
                && (subscription.laneId() == null || Objects.equals(subscription.laneId(), signal.laneId()));
    }

    private boolean permitted(Subscription subscription) {
        if (subscription.token() == null) {
            return false;
        }
        try {
            return TenantUtils.execute(subscription.tenantId(), () -> {
                var token = tokens.checkAccessToken(subscription.token());
                if (!Objects.equals(token.getUserId(), subscription.userId())
                        || !Objects.equals(token.getTenantId(), subscription.tenantId())
                        || !Objects.equals(token.getUserType(), UserTypeEnum.ADMIN.getValue())) {
                    return false;
                }
                var scope = access.forUser(subscription.tenantId(), subscription.userId());
                catalog.scopedProject(subscription.projectId(), scope);
                return (subscription.laneId() == null
                        || data.laneExists(subscription.tenantId(), subscription.projectId(), subscription.laneId()))
                        && (subscription.debug()
                        ? permissions.hasAnyPermissions(subscription.userId(), "parking:device:debug")
                        : permissions.hasAnyPermissions(subscription.userId(), "parking:dashboard:query",
                                "parking:workbench:query", "parking:passage:query"));
            });
        } catch (RuntimeException error) {
            return false;
        }
    }

    private void denied(WebSocketSession session) {
        subscribers.remove(session.getId());
        sender.sendObject(session.getId(), "parking-subscription", Map.of("accepted", false));
    }

    public record SubscriptionRequest(Long projectId, Long laneId, boolean debug) {}
    private record Subscription(WebSocketSession session, long tenantId, long userId, long projectId,
                                Long laneId, boolean debug, String token) {}
    public record Notice(String type, long projectId, Long laneId) {}
}
