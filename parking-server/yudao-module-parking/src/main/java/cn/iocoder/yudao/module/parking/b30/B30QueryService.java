package cn.iocoder.yudao.module.parking.b30;

import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import cn.iocoder.yudao.module.parkingdevice.b30.B30MqttClient;
import cn.iocoder.yudao.module.parkingdevice.b30.B30Properties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeoutException;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.FORBIDDEN;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static java.util.Map.entry;

@Service
@RequiredArgsConstructor
public class B30QueryService {
    private static final Map<String, String> QUERY_PERMISSIONS = Map.ofEntries(
            entry("AreaQuery", "area"),
            entry("SentryHostQuery", "lane"),
            entry("LaneQuery", "lane"),
            entry("GetLaneStatus", "lane"),
            entry("GetLaneOrder", "order"),
            entry("GetOrderPrice", "order"),
            entry("CarTypeQuery", "vehicle"),
            entry("CardTypeQuery", "vehicle"),
            entry("ReserveCarQuery", "vehicle"),
            entry("MonthlyCarQuery", "vehicle"),
            entry("BusinessCarQuery", "vehicle"),
            entry("BlackListQuery", "vehicle"),
            entry("ParkingOrderQuery", "order"),
            entry("PaymentOrderQuery", "payment"),
            entry("PaymentOrderDetailQuery", "payment"),
            entry("OpenGateQuery", "device"),
            entry("CouponSchemeQuery", "billing"),
            entry("PlateCouponQuery", "billing"));

    private final SecurityFrameworkService permissions;
    private final ProjectAccess access;
    private final CatalogService catalog;
    private final B30Properties properties;
    private final B30MqttClient mqtt;

    public B30MqttClient.Reply query(long projectId, String route, ObjectNode request) {
        String permission = QUERY_PERMISSIONS.get(route);
        if (permission == null) {
            throw CatalogErrors.invalid("不支持该 B30 查询路由");
        }
        if (!permissions.hasPermission("parking:" + permission + ":query")) {
            throw exception(FORBIDDEN);
        }
        ProjectAccess.Scope scope = access.current();
        var project = catalog.scopedProject(projectId, scope);
        if (!properties.enabled() || properties.tenantId() != scope.tenantId()
                || properties.projectId() != projectId || !Boolean.TRUE.equals(project.getEnabled())) {
            throw CatalogErrors.invalid("该项目未启用 B30 MQTT 对接");
        }
        ObjectNode data = queryData(route, request);
        try {
            return mqtt.request(route, data);
        } catch (TimeoutException exception) {
            throw CatalogErrors.invalid("B30 未在约定时间内返回业务响应");
        } catch (IOException | MqttException exception) {
            throw CatalogErrors.invalid("B30 MQTT 连接或收发不可用，请检查服务及主题配置");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw CatalogErrors.invalid("B30 查询已中断");
        } catch (IllegalArgumentException exception) {
            throw CatalogErrors.invalid("B30 查询参数超出允许范围");
        }
    }

    private ObjectNode queryData(String route, ObjectNode request) {
        ObjectNode data = request == null ? JsonNodeFactory.instance.objectNode() : request.deepCopy();
        if (route.endsWith("Query")) {
            applyIntegerDefault(data, "PageIndex", 1, 1, Integer.MAX_VALUE);
            applyIntegerDefault(data, "PageSize", 20, 1, 100);
            applyIntegerDefault(data, "OrderType", 0, 0, 1);
            return data;
        }
        String field = route.equals("GetOrderPrice") ? "orderNo" : "LaneNo";
        JsonNode identifier = data.path(field);
        if (!identifier.isTextual() || identifier.asText().isBlank()) {
            throw CatalogErrors.invalid("B30 查询需要参数 " + field);
        }
        return data;
    }

    private void applyIntegerDefault(ObjectNode data, String key, int defaultValue, int min, int max) {
        JsonNode value = data.get(key);
        if (value == null) {
            data.put(key, defaultValue);
        } else if (!value.isIntegralNumber() || !value.canConvertToInt()
                || value.intValue() < min || value.intValue() > max) {
            throw CatalogErrors.invalid("B30 查询参数 " + key + " 超出允许范围");
        }
    }
}
