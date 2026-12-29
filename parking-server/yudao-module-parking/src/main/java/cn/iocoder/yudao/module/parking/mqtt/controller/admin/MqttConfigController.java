package cn.iocoder.yudao.module.parking.mqtt.controller.admin;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parkingdevice.mqtt.BrokerSettings;
import cn.iocoder.yudao.module.parkingdevice.mqtt.MqttTransport;
import lombok.RequiredArgsConstructor;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.FORBIDDEN;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking/mqtt-config")
@RequiredArgsConstructor
public class MqttConfigController {
    private final SecurityFrameworkService security;
    private final MqttTransport transport;

    @GetMapping
    public CommonResult<MqttTransport.State> get() {
        return execute(transport::state);
    }

    @PostMapping("/test")
    @ApiAccessLog(requestEnable = false)
    public CommonResult<Long> test(@RequestBody BrokerSettings request) {
        return execute(() -> transport.test(request));
    }

    @PostMapping("/save")
    @ApiAccessLog(requestEnable = false)
    public CommonResult<MqttTransport.State> save(@RequestBody BrokerSettings request) {
        return execute(() -> transport.apply(request, false));
    }

    @PostMapping("/reset")
    public CommonResult<MqttTransport.State> reset() {
        return execute(() -> transport.apply(null, true));
    }

    private <T> CommonResult<T> execute(Operation<T> operation) {
        var user = SecurityFrameworkUtils.getLoginUser();
        if (user == null || !Long.valueOf(1).equals(user.getTenantId())
                || TenantContextHolder.getRequiredTenantId() != 1L
                || !security.hasRole("super_admin") || !security.hasPermission("parking:mqtt:manage")) {
            throw exception(FORBIDDEN);
        }
        try {
            return success(operation.run());
        } catch (IllegalArgumentException e) {
            throw CatalogErrors.invalid(e.getMessage());
        } catch (MqttException e) {
            throw CatalogErrors.invalid("MQTT 连接或订阅失败，请检查地址、账号、证书和主题权限（错误码 "
                    + e.getReasonCode() + "）");
        }
    }

    private interface Operation<T> {
        T run() throws MqttException;
    }
}
