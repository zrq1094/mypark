package cn.iocoder.yudao.module.parking.device.service;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.driver.led.S100Protocol;
import cn.iocoder.yudao.module.parkingdevice.driver.led.FangKongProtocol;
import cn.iocoder.yudao.module.parkingdevice.driver.led.S100Protocol.Line;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class CameraLedService {
    private final JdbcClient jdbc;
    private final DeviceStore devices;
    private final HuaxiaControlService control;
    public record Settings(boolean enabled, @Min(1) @Max(2) int channelNo, @Min(0) @Max(255) int addressNo,
                           boolean voice, @Min(6) @Max(60) int secondsOn, Boolean vacancyEnabled) {
        public Settings(boolean enabled, int channelNo, int addressNo, boolean voice, int secondsOn) {
            this(enabled,channelNo,addressNo,voice,secondsOn,false);
        }
        // 兼容旧配置和旧客户端，自动提示始终开启。
        public Settings { enabled = true; }
    }
    public record Prompt(DeviceContext device, Instant at, String plate, String type, String decision, Long session, Long passageId) {
        public Prompt(DeviceContext device, Instant at, String plate, String type, String decision, Long session) {
            this(device,at,plate,type,decision,session,null);
        }
    }
    private static final int GREEN=0x00FF00, RED=0xFF0000, YELLOW=0xFFFF00;

    private DeviceContext configured(long id) {
        var d = control.device(id);
        if (!d.hasDisplayBoard()) throw CatalogErrors.invalid("请在设备编辑中选择 S100 或方控控制卡");
        return d;
    }

    public Settings get(long id) { return settings(configured(id)); }

    Settings settings(DeviceContext d) {
        return jdbc.sql("""
                SELECT enabled,channel_no,address_no,voice,seconds_on,vacancy_enabled FROM park_camera_led
                WHERE tenant_id=? AND project_id=? AND lane_id=? AND device_id=? AND serial=? AND board_type=?
                """).params(d.tenantId(),d.projectId(),d.laneId(),d.id(),d.deviceSn(),d.boardType())
                .query(Settings.class).optional().orElse(new Settings(true,1,d.hasFangKong()?100:0,true,10));
    }

    public void save(long id, Settings s) {
        var d = configured(id);
        if (!d.hasS100() && Boolean.TRUE.equals(s.vacancyEnabled()))
            throw CatalogErrors.invalid("余位显示仅支持 S100 控制卡");
        boolean show = d.hasS100() && (s.vacancyEnabled()!=null ? s.vacancyEnabled() : settings(d).vacancyEnabled());
        var now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO park_camera_led(tenant_id,project_id,lane_id,device_id,serial,board_type,enabled,channel_no,address_no,voice,seconds_on,
                    vacancy_enabled,vacancy_requested_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE
                    vacancy_requested_at=CASE WHEN vacancy_enabled<>?
                        OR (? AND (channel_no<>? OR address_no<>?))
                        THEN ? ELSE vacancy_requested_at END,
                    vacancy_enabled=VALUES(vacancy_enabled),enabled=VALUES(enabled),channel_no=VALUES(channel_no),
                    address_no=VALUES(address_no),voice=VALUES(voice),seconds_on=VALUES(seconds_on)
                """).params(d.tenantId(),d.projectId(),d.laneId(),d.id(),d.deviceSn(),d.boardType(),
                s.enabled(),s.channelNo(),s.addressNo(),s.voice(),s.secondsOn(),show,show ? now : null,
                show,show,s.channelNo(),s.addressNo(),now).update();
    }

    private final cn.iocoder.yudao.module.parking.payment.WechatSettings scanSettings;

    public record QrPage(long laneId, String direction, String url, int channelNo, int addressNo) {}

    private String laneUrl(DeviceContext d,String base) {
        return cn.iocoder.yudao.module.parking.payment.WechatSettings.laneUrl(jdbc,base,d.tenantId(),
                d.projectId(),d.laneId(),d.direction());
    }

    private QrPage page(DeviceContext d) {
        if (!"ENTRY".equals(d.direction()) && !"EXIT".equals(d.direction()))
            throw CatalogErrors.invalid("车道方向无效");
        String qrBase=scanSettings.page(d.tenantId(),d.projectId());
        if (qrBase == null || !qrBase.matches("https?://[^?#\\s]+"))
            throw CatalogErrors.invalid("请配置车主端地址 MR_LANE_QR_URL，不含查询参数和片段");
        var s = settings(d);
        return new QrPage(d.laneId(),d.direction(),laneUrl(d,qrBase),s.channelNo(),s.addressNo());
    }

    public QrPage preview(long id) { return page(configured(id)); }

    public String downloadQr(long id, QrPage expected) {
        var d = configured(id);
        var qr = page(d);
        if (!qr.equals(expected)) throw CatalogErrors.invalid("车道、二维码或串口配置已变化，请重新确认");
        var operator = SecurityFrameworkUtils.getLoginUserId();
        if (operator == null) throw CatalogErrors.scope();
        boolean entry = "ENTRY".equals(qr.direction());
        String frame;
        try {
            frame = d.hasFangKong() ? FangKongProtocol.laneQr(qr.addressNo(),qr.url()) : S100Protocol.laneQr(qr.addressNo(),entry,qr.url());
        } catch (IllegalArgumentException ex) {
            throw CatalogErrors.invalid(d.hasFangKong() ? "方控二维码链接须为 ASCII 字符且不超过 180 字节" : "二维码链接须使用 ASCII 字符且透传帧不能超过 255 字节");
        }
        return control.dispatch(d,HuaxiaAction.LED,false,entry ? "入口二维码" : "出口二维码",operator,frame,qr.channelNo());
    }

    public void manualOpen(DeviceContext d) {
        if (!d.hasDisplayBoard()) return;
        var s = settings(d);
        String message = "人工开闸成功";
        String frame = render(d,s,"","",message,"",message,GREEN);
        control.dispatch(d,HuaxiaAction.LED,false,message,null,frame,s.channelNo());
    }

    public String test(long id) {
        var d = configured(id);
        var operator = SecurityFrameworkUtils.getLoginUserId();
        if (operator == null) throw CatalogErrors.scope();
        var s = settings(d);
        String frame = render(d,s,"屏显测试","QY".equals(d.brand()) ? "芊熠相机" : "VZ".equals(d.brand()) ? "臻识相机" : "华夏相机","RS485-"+s.channelNo(),"欢迎光临","欢迎光临",GREEN);
        return control.dispatch(d,HuaxiaAction.LED,false,"屏显测试",operator,frame,s.channelNo());
    }

    // Isolate peripheral failures from the parking transaction and its gate command.
    @TransactionalEventListener
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public void prompt(Prompt e) {
        var d = e.device();
        boolean exitPlate = "RECOGNIZED_ONLY".equals(e.decision()) && "QY".equals(d.brand())
                && "EXIT".equals(d.direction()) && d.hasDisplayBoard();
        boolean huaxiaPlate = "RECOGNIZED_ONLY".equals(e.decision()) && "HX".equals(d.brand());
        boolean deskExit = "DESK_EXIT".equals(e.decision()) && "EXIT".equals(d.direction());
        boolean deskEntry = "DESK_ENTRY".equals(e.decision()) && "ENTRY".equals(d.direction());
        boolean noCharge = "EXIT".equals(d.direction()) && ("NO_CHARGE".equals(e.decision()) || "PENDING_EXIT".equals(e.decision()));
        boolean independent = ("ENTRY".equals(d.direction()) && "MANUAL_REQUIRED".equals(e.decision()) && !d.liveGate())
                || huaxiaPlate || exitPlate || deskExit || deskEntry || "NO_CHARGE".equals(e.decision())
                || ("PAYMENT_REQUIRED".equals(e.decision()) && "EXIT".equals(d.direction()) && !d.liveGate());
        if (!d.hasDisplayBoard() || (!independent && !d.liveGate()) || e.at().isBefore(Instant.now().minusSeconds(25))
                || e.at().isAfter(Instant.now().plusSeconds(3))) return;
        try {
            var s = settings(d);
            var current = devices.byId(d.id()).filter(c -> c.hasDisplayBoard() && c.boardType().equals(d.boardType()) && c.brand().equals(d.brand()) && (independent || c.liveGate()) && c.online() && c.tenantId()==d.tenantId()
                    && c.projectId()==d.projectId() && c.laneId()==d.laneId() && c.deviceSn().equals(d.deviceSn())
                    && c.direction().equals(d.direction()));
            if (current.isEmpty()) return;
            if (independent && !jdbc.sql("""
                    SELECT EXISTS(SELECT 1 FROM park_device WHERE id=? AND tenant_id=? AND project_id=?
                        AND lane_id=? AND code=? AND position='PRIMARY' AND enabled=1 AND deleted=0)
                    """).params(d.id(),d.tenantId(),d.projectId(),d.laneId(),d.deviceSn()).query(Boolean.class).single()) return;
            boolean entryWelcome = "ENTRY".equals(d.direction())
                    && (deskEntry || huaxiaPlate || "PENDING_ENTRY".equals(e.decision()) || "ENTRY_UPDATED".equals(e.decision()));
            var words = words(e);
            String frame;
            if ("NO_PLATE".equals(e.decision())) {
                String qrBase=scanSettings.page(d.tenantId(),d.projectId());
                if (!d.hasS100() || qrBase==null || !qrBase.matches("https?://[^?#\\s]+")) return;
                boolean entry="ENTRY".equals(d.direction());
                String url=qrBase+"#scan="+e.plate();
                frame=entry ? S100Protocol.laneQr(s.addressNo(),true,url)
                        : S100Protocol.paymentQr(s.addressNo(),url,"无牌车扫码出场",s.voice(),25);
            } else if (entryWelcome || deskExit || noCharge) {
                String message = words.message().isEmpty() ? (entryWelcome ? "欢迎光临" : "一路顺风") : words.message();
                frame = !entryWelcome && !words.configured()
                        ? greeting(d,s,e.plate(),message)
                        : fourLinePrompt(d,s,e.plate(),words.label(),message,"",GREEN);
            } else if (huaxiaPlate || exitPlate) {
                frame = words.configured() ? fourLinePrompt(d,s,e.plate(),words.label(),"请等待",words.message(),YELLOW)
                        : huaxiaPlate ? greeting(d,s,e.plate(),"请等待")
                        : render(d,s,"出口",e.plate(),"车辆识别","请等待",e.plate()+",请等待",YELLOW);
            } else {
                frame = format(e,s,words);
            }
            if (frame != null) control.dispatch(current.get(),HuaxiaAction.LED,false,e.decision(),null,frame,s.channelNo());
        } catch (RuntimeException ex) {
            log.warn("LED prompt failed for device {} ({})",d.id(),ex.getClass().getSimpleName());
        }
    }

    private String paymentQr(DeviceContext device, Settings settings, String text) {
        if (!device.hasS100() || !"EXIT".equals(device.direction())) return null;
        String qrBase=scanSettings.page(device.tenantId(),device.projectId());
        if (qrBase == null || !qrBase.matches("https?://[^?#\\s]+")) return null;
        try {
            // S100 V2.8 0xE1: ST=0 holds the payment page until the next display command.
            return S100Protocol.paymentQr(settings.addressNo(),laneUrl(device,qrBase),
                    text,settings.voice(),0);
        } catch (IllegalArgumentException ex) {
            log.warn("S100 payment QR exceeds display limits for device {}",device.id());
            return null;
        }
    }

    public String replayCharge(DeviceContext device,String plate,long cents,Long seconds,long operator) {
        if (!device.hasDisplayBoard()) throw CatalogErrors.invalid("请先配置出口控制卡");
        var s=settings(device);
        if (!s.voice()) throw CatalogErrors.invalid("请先开启语音");
        String amount="请缴费"+BigDecimal.valueOf(cents,2).stripTrailingZeros().toPlainString()+"元";
        String duration="";
        if (seconds!=null && seconds>=0) {
            long minutes=seconds/60;
            duration="停车"+(minutes>=60?minutes/60+"小时":"")+(minutes<60 || minutes%60!=0?minutes%60+"分":"");
        }
        String speech=plate+(duration.isEmpty()?"":","+duration)+","+amount;
        String frame=paymentQr(device,s,duration.isEmpty() ? plate+"\r"+amount : String.join("\r",plate,duration,amount));
        if (frame == null) frame=render(device,s,"出口",plate,duration.endsWith("分")?duration+"钟":duration,amount,speech,YELLOW);
        return control.dispatch(device,HuaxiaAction.LED,false,"收费语音重播",operator,frame,s.channelNo());
    }

    private static String vehicleLabel(String type) {
        return switch (String.valueOf(type)) {
            case "MONTHLY" -> "月租车";
            case "FREE" -> "免费车";
            case "TEMPORARY" -> "临时车";
            case "BLACKLIST" -> "黑名单车辆";
            default -> "车辆识别";
        };
    }

    private record Words(String label, String message, boolean configured) {}

    // Match the lane rule's effective type at recognition time, including the tenant's category fallback.
    private Words words(Prompt e) {
        var d = e.device();
        var fallback = new Words(vehicleLabel(e.type()),"",false);
        if (e.type()==null || "BLACKLIST".equals(e.type())) return fallback;
        var at = LocalDateTime.ofInstant(e.at(),ZoneOffset.UTC);
        return jdbc.sql("""
                SELECT display_name,entry_voice,exit_voice FROM park_vehicle_type
                WHERE tenant_id=? AND deleted=0 AND id=COALESCE(
                  (SELECT m.vehicle_type_id FROM park_month_access m
                    WHERE m.tenant_id=? AND m.project_id=? AND m.plate_no=? AND m.enabled=1 AND ?='MONTHLY'
                      AND m.starts_at<=? AND m.ends_at>? ORDER BY m.ends_at DESC,m.id DESC LIMIT 1),
                  (SELECT v.vehicle_type_id FROM park_vehicle v
                    WHERE v.tenant_id=? AND v.project_id=? AND v.plate_no=? AND v.enabled=1 LIMIT 1),
                  (SELECT t.id FROM park_vehicle_type t
                    WHERE t.tenant_id=? AND t.category=? AND t.deleted=0 ORDER BY t.id LIMIT 1))
                """).params(d.tenantId(),d.tenantId(),d.projectId(),e.plate(),e.type(),at,at,
                        d.tenantId(),d.projectId(),e.plate(),d.tenantId(),e.type())
                .query((rs,n) -> {
                    String label = rs.getString("display_name");
                    String message = rs.getString("ENTRY".equals(d.direction()) ? "entry_voice" : "exit_voice");
                    if (label == null || label.isBlank() || label.getBytes(java.nio.charset.Charset.forName("GBK")).length>32)
                        label = "";
                    return new Words(label.isEmpty() ? fallback.label() : label, message,
                            !label.isEmpty() || !message.isEmpty());
                }).optional().orElse(fallback);
    }

    private String format(Prompt e, Settings s, Words words) {
        var d = e.device();
        String type = words.label();
        boolean temporary = "TEMPORARY".equals(e.type());
        String detail = "ENTRY".equals(d.direction()) ? "入口" : "出口";
        String message;
        int color = GREEN;
        switch (e.decision()) {
            case "PAYMENT_REQUIRED" -> {
                Long cents = jdbc.sql("""
                        SELECT due_cents FROM park_order WHERE tenant_id=? AND project_id=? AND session_id=? AND plate_no=?
                        """).params(d.tenantId(),d.projectId(),e.session(),e.plate()).query(Long.class).optional().orElse(0L);
                if (cents<=0) return null;
                String amount = cents % 100 == 0 ? Long.toString(cents / 100) : BigDecimal.valueOf(cents,2).toPlainString();
                message = "请缴费"+amount+"元";
                String qr = paymentQr(d,s,String.join("\r",type,e.plate(),message));
                if (qr != null) return qr;
                if (temporary) return fourLinePrompt(d,s,type,e.plate(),message,"一路平安",YELLOW);
                detail = "待缴费";
                color = YELLOW;
            }
            case "MANUAL_REQUIRED" -> {
                if ("ENTRY".equals(d.direction())) {
                    if (e.passageId()!=null) {
                        int duration = jdbc.sql("""
                                SELECT TIMESTAMPDIFF(SECOND,occurred_at,entry_deadline) FROM park_pass_record
                                WHERE tenant_id=? AND project_id=? AND id=? AND device_id=? AND lane_id=?
                                  AND entry_deadline IS NOT NULL
                                """).params(d.tenantId(),d.projectId(),e.passageId(),d.id(),d.laneId()).query(Integer.class).optional().orElse(25);
                        s = new Settings(true,s.channelNo(),s.addressNo(),s.voice(),duration);
                    }
                    return fourLinePrompt(d,s,type,e.plate(),"请稍后",words.message(),YELLOW);
                }
                if (words.configured()) return fourLinePrompt(d,s,type,e.plate(),"请等待人工放行",words.message(),YELLOW);
                message = "请等待人工放行";
                color = YELLOW;
            }
            default -> {
                detail = switch (e.decision()) {
                    case "PARK_FULL" -> "车位已满";
                    case "NO_ENTRY","NO_RECENT_EXIT" -> "无入场记录";
                    case "DUPLICATE_ENTRY" -> "车辆已在场";
                    case "BLACKLIST","LANE_DENIED" -> "禁止通行";
                    default -> "请联系管理员";
                };
                color = RED;
                message = "禁止通行".equals(detail) ? "请联系管理员" : "请等待人工放行";
            }
        }
        String speech = e.plate()+","+("禁止通行".equals(detail) ? detail : message);
        return render(d,s,e.plate(),type,detail,message,speech,color);
    }

    private static String greeting(DeviceContext device, Settings settings, String plate, String message) {
        // Keep both texts on the first two rows, including panels with only two visible lines.
        return render(device,settings,plate,message,"","",plate+","+message,GREEN);
    }

    private static String fourLinePrompt(DeviceContext d, Settings s, String type, String plate, String third, String fourth, int color) {
        String speech = String.join(",", type, plate, third) + (fourth.isEmpty() ? "" : ","+fourth);
        return render(d,s,type,plate,third,fourth,speech,color);
    }

    private static String render(DeviceContext d, Settings s,String first,String second,String detail,String message,String speech,int color) {
        var lines = List.of(new Line(first,GREEN,0),new Line(second,YELLOW,0),
                new Line(detail,color,0),new Line(message,color,0));
        return d.hasFangKong() ? FangKongProtocol.display(s.addressNo(),s.secondsOn(),lines,s.voice()?speech:"")
                : S100Protocol.display(s.addressNo(),s.secondsOn(),lines,s.voice()?speech:"");
    }
}
