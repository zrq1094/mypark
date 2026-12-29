package cn.iocoder.yudao.module.parkingdevice.core.driver;

import cn.iocoder.yudao.module.parkingdevice.core.capability.DeviceCapability;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceCommand;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceEvent;
import cn.iocoder.yudao.module.parkingdevice.core.model.EncodedCommand;
import java.util.List;
import java.util.Set;

public interface DeviceDriver {
    String getBrand();
    boolean supports(DeviceContext context);
    List<DeviceEvent> decode(DeviceContext context, String topic, byte[] payload);
    default EncodedCommand response(DeviceEvent event) { return null; }
    EncodedCommand encode(DeviceContext context, DeviceCommand command);
    Set<DeviceCapability> getCapabilities(DeviceContext context);
}
