package cn.iocoder.yudao.module.parking.device.service;

import cn.iocoder.yudao.module.parking.image.ParkingImageService;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.mqtt.MqttTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class ManualOpenFeedback {
    private final JdbcClient jdbc;
    private final DeviceStore devices;
    private final CameraLedService led;
    private final ParkingImageService images;
    private final MqttTransport transport;
    private final ObjectMapper json;

    // Direct opens also need a voice prompt. Desk passages already have their own prompt.
    @TransactionalEventListener
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public void handle(DeviceEvent event) {
        var d = event.device();
        if (!d.supportedCamera() || event.historical()) return;
        if (event.eventType()==EventType.IMAGE_UPLOAD && "HX".equals(d.brand())
                && "capReport".equals(event.data().path("cmd").asText())) {
            try {
                images.attachCapture(event);
            } catch (Exception ex) {
                log.warn("Manual capture rejected for device {}", d.id());
            }
            return;
        }
        if (event.eventType()!=EventType.COMMAND_REPLY || !"ok".equals(event.data().path("status").asText())) return;
        String request = HuaxiaAction.nextId(Instant.now());
        int claimed = jdbc.sql("""
                UPDATE park_device_command SET capture_request=?
                WHERE command_id=? AND tenant_id=? AND project_id=? AND lane_id=? AND device_id=?
                  AND command_type=? AND operator_id IS NOT NULL AND simulated=0
                  AND (event_id IS NULL OR event_id LIKE 'desk-%' OR event_id LIKE 'manual-%')
                  AND status='EXECUTED' AND capture_request IS NULL
                """).params(request,event.eventId(),d.tenantId(),d.projectId(),d.laneId(),d.id(),d.brand()+"_OPEN").update();
        if (claimed!=1 || devices.byId(d.id()).filter(c -> c.online() && c.tenantId()==d.tenantId()
                && c.projectId()==d.projectId() && c.laneId()==d.laneId() && c.brand().equals(d.brand())
                && c.deviceSn().equals(d.deviceSn())).isEmpty()) return;
        if ("HX".equals(d.brand())) {
            try {
                Instant now = Instant.now();
                var body = json.createObjectNode().put("cmd","capture").put("msgId",request).put("utcTs",now.getEpochSecond());
                transport.publishOnce(new EncodedCommand("/device/"+d.deviceSn()+"/get",json.writeValueAsBytes(body)),
                        now.plusSeconds(5).toEpochMilli());
            } catch (Exception ex) {
                log.warn("Manual capture request failed for device {}",d.id());
            }
        }
        if (jdbc.sql("""
                SELECT COUNT(*) FROM park_device_command WHERE tenant_id=? AND project_id=? AND device_id=?
                  AND command_id=? AND event_id IS NULL
                """).params(d.tenantId(),d.projectId(),d.id(),event.eventId()).query(Integer.class).single()==0) return;
        try {
            led.manualOpen(d);
        } catch (RuntimeException ex) {
            log.warn("Manual open prompt failed for device {}",d.id());
        }
    }
}
