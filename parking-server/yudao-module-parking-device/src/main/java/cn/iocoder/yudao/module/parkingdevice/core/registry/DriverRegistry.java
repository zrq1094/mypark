package cn.iocoder.yudao.module.parkingdevice.core.registry;

import cn.iocoder.yudao.module.parkingdevice.core.driver.DeviceDriver;
import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class DriverRegistry {
    private final Map<String, DeviceDriver> drivers;

    public DriverRegistry(List<DeviceDriver> drivers) {
        this.drivers = drivers.stream().collect(Collectors.toUnmodifiableMap(DeviceDriver::getBrand, Function.identity()));
    }

    public DeviceDriver get(DeviceContext context) {
        DeviceDriver driver = drivers.get(context.brand());
        if (driver == null || !driver.supports(context)) {
            throw new ProtocolException("NOT_SUPPORTED");
        }
        return driver;
    }
}
