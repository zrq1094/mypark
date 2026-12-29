package cn.iocoder.yudao.module.parking.device.service;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogType;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import cn.iocoder.yudao.module.parking.device.dal.DeviceHistory;
import cn.iocoder.yudao.module.parkingdevice.core.capability.DeviceCapability;
import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.CommandType;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.core.registry.DriverRegistry;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.service.DeviceCommandService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class DeviceOperations {
    private final CatalogService catalog;
    private final cn.iocoder.yudao.module.parking.session.service.LaneGateRules rules;
    private final ProjectAccess access;
    private final DeviceStore store;
    private final DeviceHistory history;
    private final DeviceCommandService commands;
    private final DriverRegistry drivers;
    private final ObjectMapper json;

    public PageResult<Map<String, Object>> messages(long deviceId, PageParam page, String type, String plate) {
        var authorized = authorized(deviceId);
        return history.messages(authorized.tenant(), authorized.project(), deviceId, page, type, plate);
    }

    public List<Map<String, Object>> commandHistory(long deviceId) {
        var authorized = authorized(deviceId);
        return history.commands(authorized.tenant(), authorized.project(), deviceId);
    }

    public PageResult<Map<String, Object>> presence(long deviceId, PageParam page) {
        var authorized = authorized(deviceId);
        return history.presence(authorized.tenant(), authorized.project(), deviceId, page);
    }

    public Set<DeviceCapability> capabilities(long deviceId) {
        var authorized = authorized(deviceId);
        try {
            return store.byId(deviceId).filter(device -> matches(device, authorized))
                    .map(device -> drivers.get(device).getCapabilities(device)).orElse(Set.of());
        } catch (ProtocolException unsupported) {
            return Set.of();
        }
    }

    public List<Map<String, Object>> alarms(long deviceId) {
        var authorized = authorized(deviceId);
        return history.alarms(authorized.tenant(), authorized.project(), deviceId);
    }

    public String send(long deviceId, CommandType type, String reason, String text) {
        var authorized = authorized(deviceId);
        DeviceContext device = store.byId(deviceId).filter(item -> matches(item, authorized))
                .orElseThrow(() -> CatalogErrors.invalid("设备已停用或不存在"));
        if (type == CommandType.OPEN_GATE && rules.restricted(device.tenantId(), device.projectId(), device.laneId())) {
            throw CatalogErrors.invalid("该车道已设置通行限制，请从值班台实时通行日志按车牌手动放行");
        }
        var data = json.createObjectNode().put("reason", reason);
        if (text != null) {
            data.put("text", text);
        }
        try {
            return commands.enqueue(device, type, null, SecurityFrameworkUtils.getLoginUserId(), reason, null, data);
        } catch (ProtocolException exception) {
            throw CatalogErrors.invalid(exception.getMessage());
        }
    }

    private AuthorizedDevice authorized(long deviceId) {
        var device = catalog.get(CatalogType.DEVICE, deviceId);
        return new AuthorizedDevice(access.current().tenantId(), device.projectId());
    }

    private boolean matches(DeviceContext device, AuthorizedDevice scope) {
        return device.tenantId() == scope.tenant() && device.projectId() == scope.project();
    }

    private record AuthorizedDevice(long tenant, long project) {}
}
