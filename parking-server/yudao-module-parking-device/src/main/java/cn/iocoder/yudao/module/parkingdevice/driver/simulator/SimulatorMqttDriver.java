package cn.iocoder.yudao.module.parkingdevice.driver.simulator;

import cn.iocoder.yudao.module.parkingdevice.core.capability.DeviceCapability;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.driver.generic.GenericMqttDriver;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import java.util.Set;

@Component
public class SimulatorMqttDriver extends GenericMqttDriver {
    public SimulatorMqttDriver(ObjectMapper json) {
        super(json);
    }

    @Override
    public String getBrand() {
        return "SIMULATOR";
    }

    @Override
    public Set<DeviceCapability> getCapabilities(DeviceContext context) {
        return Set.of(DeviceCapability.values());
    }
}
