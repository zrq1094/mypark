package cn.iocoder.yudao.module.parking.device.service;

import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.driver.led.S100Protocol;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class S100VacancyService {
    private final JdbcClient db;
    private final DeviceStore devices;
    private final HuaxiaControlService control;
    private final ParkingLedger ledger;

    record Screen(long tenantId, long projectId, long laneId, long deviceId, String serial,
                  int channelNo, int addressNo, int secondsOn, boolean vacancyEnabled,
                  LocalDateTime vacancyRequestedAt, int capacity) {}
    record Last(String reason, String status, LocalDateTime createdAt) {}
    private static final Set<String> PAYMENT = Set.of("PAYMENT_REQUIRED","收费语音重播");
    private static final Set<String> QR = Set.of("入口二维码","出口二维码");

    @Scheduled(fixedDelay=3000)
    public void refresh() {
        var screens = db.sql("""
                SELECT c.tenant_id,c.project_id,c.lane_id,c.device_id,c.serial,c.channel_no,c.address_no,
                       c.seconds_on,c.vacancy_enabled,c.vacancy_requested_at,p.capacity
                  FROM park_camera_led c JOIN park_project p ON p.id=c.project_id AND p.tenant_id=c.tenant_id
                  JOIN park_device d ON d.id=c.device_id AND d.tenant_id=c.tenant_id AND d.project_id=c.project_id
                    AND d.lane_id=c.lane_id AND d.code=c.serial AND d.board_type=c.board_type
                 WHERE c.board_type='S100' AND (c.vacancy_enabled=1 OR c.vacancy_requested_at IS NOT NULL)
                   AND p.enabled=1 AND p.deleted=0 AND d.enabled=1 AND d.deleted=0 AND d.online=1
                """).query(Screen.class).list();
        var counts = new HashMap<Long,Integer>();
        for (var s : screens) {
            try {
                int free = !s.vacancyEnabled() ? 0 : counts.computeIfAbsent(s.projectId(), id ->
                        ledger.remainingSpaces(s.tenantId(),id,s.capacity()));
                sync(s,free);
            } catch (RuntimeException ex) {
                log.warn("S100 vacancy sync failed for device {} ({})",s.deviceId(),ex.getClass().getSimpleName());
            }
        }
    }

    private void sync(Screen s, int free) {
        var d = devices.byId(s.deviceId()).filter(c -> c.hasS100() && c.enabled() && c.online()
                && c.tenantId()==s.tenantId() && c.projectId()==s.projectId() && c.laneId()==s.laneId()
                && c.deviceSn().equals(s.serial())).orElse(null);
        if (d==null) return;
        String reason = s.vacancyEnabled() ? "余位显示 "+free : "关闭余位显示";
        var last = db.sql("""
                SELECT reason,status,created_at FROM park_device_command
                 WHERE tenant_id=? AND project_id=? AND lane_id=? AND device_id=? AND simulated=0
                   AND command_type=? AND reason NOT IN ('调整显示亮度','调整音量') ORDER BY id DESC LIMIT 1
                """).params(s.tenantId(),s.projectId(),s.laneId(),s.deviceId(),d.brand()+"_LED")
                .query(Last.class).optional().orElse(null);
        if (last!=null) {
            boolean newer = s.vacancyRequestedAt()==null || !last.createdAt().isBefore(s.vacancyRequestedAt());
            if (newer && reason.equals(last.reason()) && "EXECUTED".equals(last.status())) {
                if (s.vacancyRequestedAt()!=null) db.sql("""
                        UPDATE park_camera_led SET vacancy_requested_at=NULL WHERE tenant_id=? AND project_id=?
                          AND lane_id=? AND device_id=? AND serial=? AND board_type='S100'
                          AND vacancy_requested_at=? AND vacancy_enabled=?
                        """).params(s.tenantId(),s.projectId(),s.laneId(),s.deviceId(),s.serial(),
                        s.vacancyRequestedAt(),s.vacancyEnabled()).update();
                return;
            }
            // Keep payment pages until the next vehicle prompt. Manual QR stays until explicitly replaced.
            if (PAYMENT.contains(last.reason()) || (newer && QR.contains(last.reason()))) return;
            if ("CREATED".equals(last.status()) || "PUBLISHED".equals(last.status())) return;
            boolean vacancy = last.reason().startsWith("余位显示 ") || "关闭余位显示".equals(last.reason());
            int delay = vacancy ? ("EXECUTED".equals(last.status()) ? 0 : 30) : s.secondsOn();
            if (last.createdAt().plusSeconds(delay).isAfter(LocalDateTime.now(ZoneOffset.UTC))) return;
        }
        control.dispatch(d,HuaxiaAction.LED,false,reason,null,
                S100Protocol.vacancy(s.addressNo(),s.vacancyEnabled(),0,free),s.channelNo());
    }
}
