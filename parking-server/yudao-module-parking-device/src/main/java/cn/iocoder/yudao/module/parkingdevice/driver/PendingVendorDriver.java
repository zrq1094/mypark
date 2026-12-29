package cn.iocoder.yudao.module.parkingdevice.driver;

import cn.iocoder.yudao.module.parkingdevice.core.capability.DeviceCapability;
import cn.iocoder.yudao.module.parkingdevice.core.driver.DeviceDriver;
import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import java.util.List;
import java.util.Set;

public abstract class PendingVendorDriver implements DeviceDriver {
    @Override
    public boolean supports(DeviceContext context) {
        return getBrand().equals(context.brand());
    }

    @Override
    public List<DeviceEvent> decode(DeviceContext context, String topic, byte[] payload) {
        throw new ProtocolException("NOT_SUPPORTED");
    }

    @Override
    public EncodedCommand encode(DeviceContext context, DeviceCommand command) {
        throw new ProtocolException("NOT_SUPPORTED");
    }

    @Override
    public Set<DeviceCapability> getCapabilities(DeviceContext context) {
        return Set.of();
    }
}
