package cn.iocoder.yudao.module.parkingdevice.driver.sfm;

import cn.iocoder.yudao.module.parkingdevice.driver.PendingVendorDriver;
import org.springframework.stereotype.Component;

@Component
public class SfmDriver extends PendingVendorDriver {
    @Override
    public String getBrand() {
        return "SFM";
    }
}
