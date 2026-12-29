package cn.iocoder.yudao.module.parking.device.service;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.driver.led.S100Protocol;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class S100LevelService {
    private final JdbcClient db;
    private final HuaxiaControlService control;
    private final CameraLedService led;

    public record Levels(@Min(10) @Max(100) Integer brightness,
                         @Min(0) @Max(100) Integer speechVolume, @Min(0) @Max(100) Integer videoVolume,
                         Boolean timedEnabled, @Min(0) @Max(1439) Integer startMinute,
                         @Min(0) @Max(1439) Integer endMinute, @Min(0) @Max(100) Integer timedVolume) {}

    private DeviceContext target(long id, int channel, int address) {
        var d = control.device(id);
        if (!d.hasS100()) throw CatalogErrors.invalid("仅支持 S100 控制卡");
        var s = led.settings(d);
        if (channel != s.channelNo() || address != s.addressNo())
            throw CatalogErrors.invalid("串口或屏地址已变化，请重新打开更多设置");
        return d;
    }

    public Levels last(long id, int channel, int address) {
        var d = target(id,channel,address);
        return db.sql("""
                SELECT brightness,speech_volume,video_volume,timed_enabled,start_minute,end_minute,timed_volume
                FROM park_s100_levels WHERE tenant_id=? AND project_id=? AND lane_id=? AND device_id=?
                    AND serial=? AND channel_no=? AND address_no=?
                """).params(d.tenantId(),d.projectId(),d.laneId(),id,d.deviceSn(),channel,address)
                .query(Levels.class).optional().orElse(new Levels(null,null,null,null,null,null,null));
    }

    public String apply(long id, int channel, int address, Levels v) {
        var d = target(id,channel,address);
        var operator = SecurityFrameworkUtils.getLoginUserId();
        if (operator == null) throw CatalogErrors.scope();
        boolean light = v.brightness()!=null;
        boolean timed = Boolean.TRUE.equals(v.timedEnabled());
        boolean hasWindow = v.startMinute()!=null || v.endMinute()!=null || v.timedVolume()!=null;
        if (light && (v.speechVolume()!=null || v.videoVolume()!=null || v.timedEnabled()!=null || hasWindow))
            throw CatalogErrors.invalid("请分别下发亮度和音量");
        if (!light && (v.speechVolume()==null || v.videoVolume()==null))
            throw CatalogErrors.invalid("请填写播报和视频音量");
        if (timed && (v.startMinute()==null || v.endMinute()==null || v.timedVolume()==null
                || v.startMinute().equals(v.endMinute())) || !timed && hasWindow)
            throw CatalogErrors.invalid("请检查分时音量和起止时间");
        String frame = light ? S100Protocol.brightness(address,v.brightness())
                : S100Protocol.volume(address,v.speechVolume(),v.videoVolume(),v.timedEnabled(),
                        timed ? v.startMinute() : 0,timed ? v.endMinute() : 0,timed ? v.timedVolume() : 0);
        String command = control.dispatch(d,HuaxiaAction.LED,false,light ? "调整显示亮度" : "调整音量",
                operator,frame,channel);
        // Remember submitted values only. The protocol does not read levels back from the board.
        db.sql("""
                INSERT INTO park_s100_levels(tenant_id,project_id,lane_id,device_id,serial,channel_no,address_no,
                    brightness,speech_volume,video_volume,timed_enabled,start_minute,end_minute,timed_volume)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE
                    brightness=COALESCE(?,brightness),speech_volume=COALESCE(?,speech_volume),
                    video_volume=COALESCE(?,video_volume),timed_enabled=COALESCE(?,timed_enabled),
                    start_minute=COALESCE(?,start_minute),end_minute=COALESCE(?,end_minute),
                    timed_volume=COALESCE(?,timed_volume)
                """).params(d.tenantId(),d.projectId(),d.laneId(),id,d.deviceSn(),channel,address,
                    v.brightness(),v.speechVolume(),v.videoVolume(),v.timedEnabled(),v.startMinute(),v.endMinute(),v.timedVolume(),
                    v.brightness(),v.speechVolume(),v.videoVolume(),v.timedEnabled(),v.startMinute(),v.endMinute(),v.timedVolume()).update();
        return command;
    }
}
