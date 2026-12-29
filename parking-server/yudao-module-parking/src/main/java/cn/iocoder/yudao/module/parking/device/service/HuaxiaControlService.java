package cn.iocoder.yudao.module.parking.device.service;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiCommands;
import cn.iocoder.yudao.module.parkingdevice.driver.vz.VzCommands;
import cn.iocoder.yudao.module.parkingdevice.mqtt.MqttTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class HuaxiaControlService {
    private final ProjectAccess access;
    private final DeviceStore store;
    private final MqttTransport transport;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;

    public record State(boolean online, boolean verified, String version,
                        List<Map<String,Object>> records) {}

    DeviceContext device(long id) {
        var scope = access.current();
        var d = store.byId(id).filter(item -> item.tenantId() == scope.tenantId())
                .orElseThrow(() -> CatalogErrors.invalid("设备、通道或停车场已停用或不存在"));
        scope.require(d.projectId());
        if (!d.supportedCamera())
            throw CatalogErrors.invalid("仅支持华夏、芊熠及臻识 MQTT 相机");
        return d;
    }

    private String version(DeviceContext d) {
        if ("VZ".equals(d.brand()) || "QY".equals(d.brand())) return jdbc.sql("""
                SELECT result FROM park_device_command WHERE tenant_id=? AND project_id=? AND device_id=?
                 AND simulated=0 AND command_type=? AND status='EXECUTED' AND result=?
                 ORDER BY id DESC LIMIT 1
                """).params(d.tenantId(),d.projectId(),d.id(),d.brand()+"_VERSION","SN "+d.deviceSn())
                .query(String.class).optional().orElse(null);
        return jdbc.sql("""
                SELECT result FROM park_device_command WHERE tenant_id=? AND project_id=? AND device_id=?
                 AND simulated=0 AND command_type='HX_VERSION' AND status='EXECUTED'
                 ORDER BY id DESC LIMIT 1
                """).params(d.tenantId(),d.projectId(),d.id()).query(String.class).optional().orElse(null);
    }

    public State state(long id) {
        var d = device(id);
        String version = version(d);
        var rows = jdbc.sql("""
                SELECT command_id AS commandId, capture_image_id AS captureImageId, capture_path IS NOT NULL AS captureExternal, SUBSTRING(command_type,4) AS action, status,
                       CASE WHEN command_type IN ('HX_LED','VZ_LED','QY_LED') AND reason IN ('入口二维码','出口二维码') THEN reason END AS qrLabel,
                       CASE WHEN command_type IN ('HX_LED','VZ_LED','QY_LED') AND reason IN ('调整显示亮度','调整音量') THEN reason END AS adjustmentLabel,
                       result, created_at AS createdAt, replied_at AS repliedAt
                FROM park_device_command WHERE tenant_id=? AND project_id=? AND device_id=?
                  AND simulated=0 AND LEFT(command_type,3)=?
                ORDER BY id DESC LIMIT 20
                """).params(d.tenantId(),d.projectId(),id,d.brand()+"_").query().listOfRows();
        return new State(d.online() && transport.isConnected(), version != null, version, rows);
    }

    public String send(long id, HuaxiaAction action, boolean confirmed, String reason) {
        if (action.listCommand()) throw CatalogErrors.invalid("请使用月租车辆名单接口");
        if (action == HuaxiaAction.LED) throw CatalogErrors.invalid("请使用屏显测试接口");
        return dispatch(device(id), action, confirmed, reason, SecurityFrameworkUtils.getLoginUserId(), null, 0);
    }

    public String controlLane(long projectId, long laneId, long deviceId, HuaxiaAction action,
                              boolean confirmed, String reason) {
        var d = device(deviceId);
        if (projectId != d.projectId() || laneId != d.laneId())
            throw CatalogErrors.invalid("车场或车道绑定已变化，请刷新画面");
        if (!action.gate() && action != HuaxiaAction.TRIGGER)
            throw CatalogErrors.invalid("仅允许道闸操作或软触发");
        return dispatch(d, action, confirmed, reason, SecurityFrameworkUtils.getLoginUserId(), null, 0);
    }

    String dispatch(DeviceContext d, HuaxiaAction action, boolean confirmed, String reason,
                    Long operator, String frame, int channel) {
        return dispatch(d, action, confirmed, reason, operator, frame, channel, null);
    }

    public record Card(long id, long revision) {}

    public String monthlyList(long projectId, long deviceId, String serial, HuaxiaAction action,
                              List<Card> cards, boolean confirmAll) {
        return monthlyList(projectId,deviceId,serial,action,cards,confirmAll,0,0);
    }

    public String monthlyList(long projectId, long deviceId, String serial, HuaxiaAction action,
                              List<Card> cards, boolean confirmAll, int batch, int total) {
        var d = device(deviceId);
        if (d.projectId() != projectId || !d.deviceSn().equals(serial) || !action.listCommand())
            throw CatalogErrors.invalid("请检查项目、相机及名单操作");
        var plates = new java.util.ArrayList<HuaxiaAction.Plate>();
        String reason;
        if (action == HuaxiaAction.LIST_CLEAR) {
            if (!confirmAll || !cards.isEmpty()) throw CatalogErrors.invalid("请确认清空相机全部黑白名单");
            reason = "清空相机全部黑白名单";
        } else {
            if (cards.isEmpty() || cards.size() > 100) throw CatalogErrors.invalid("请选择 1 至 100 条月租");
            var expected = new java.util.HashMap<Long,Long>();
            for (var card : cards) {
                if (card == null || expected.put(card.id(),card.revision()) != null)
                    throw CatalogErrors.invalid("月租记录无效或重复");
            }
            boolean add = action == HuaxiaAction.LIST_ADD;
            var format = java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");
            var seen = new java.util.HashSet<String>();
            jdbc.sql("""
                    SELECT c.area_ids,c.id,c.revision,c.plate_no,c.enabled,c.starts_at,c.ends_at,p.timezone
                    FROM park_month_card c JOIN park_project p ON p.tenant_id=c.tenant_id AND p.id=c.project_id
                    WHERE c.tenant_id=:tenant AND c.project_id=:project AND c.deleted=0 AND p.deleted=0
                      AND p.enabled=1 AND c.id IN (:ids) ORDER BY c.id
                    """).param("tenant",d.tenantId()).param("project",projectId).param("ids",List.copyOf(expected.keySet()))
                    .query(rs -> {
                        if (!expected.remove(rs.getLong("id"),rs.getLong("revision")))
                            throw CatalogErrors.invalid("月租已变化，请刷新后重试");
                        var zone = java.time.ZoneId.of(rs.getString("timezone"));
                        var start = rs.getObject("starts_at",LocalDateTime.class).atOffset(ZoneOffset.UTC);
                        var end = rs.getObject("ends_at",LocalDateTime.class).atOffset(ZoneOffset.UTC);
                        String from = format.format(start.atZoneSameInstant(zone));
                        String to = format.format(end.atZoneSameInstant(zone));
                        if (add && !cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.allowsArea(
                                jdbc,d.tenantId(),projectId,rs.getString("area_ids"),null,d.laneId()))
                            throw CatalogErrors.invalid("该月租未授权相机所在停车区域");
                        if (add && (!rs.getBoolean("enabled") || !end.toInstant().isAfter(Instant.now()) || from.compareTo(to)>=0))
                            throw CatalogErrors.invalid("请仅选择已启用、未过期且有效期正确的月租");
                        for (String plate : rs.getString("plate_no").split(",")) {
                            if (plate.isBlank() || plate.length()>15 || !seen.add(plate))
                                throw CatalogErrors.invalid("车牌为空、超过 15 个字符或重复，请检查所选月租");
                            plates.add(new HuaxiaAction.Plate(plate,from,to));
                        }
                    });
            if (!expected.isEmpty() || plates.isEmpty() || plates.size()>100)
                throw CatalogErrors.invalid("月租已变化或超过每批 100 个车牌，请重新选择");
            if ("QY".equals(d.brand())) {
                if ((total != plates.size() && (total != 0 || plates.size()>10)) || batch<0 || batch>(plates.size()-1)/10)
                    throw CatalogErrors.invalid("芊熠名单数量或分批序号有误，请刷新后重新选择");
                int first = batch*10;
                plates.subList(Math.min(first+10,plates.size()),plates.size()).clear();
                plates.subList(0,first).clear();
            }
            reason = (add ? "月租白名单下载 " : "相机名单删除 ") + plates.size() + " 个车牌";
        }
        return dispatch(d,action,confirmAll,reason,SecurityFrameworkUtils.getLoginUserId(),null,0,plates);
    }

    private String dispatch(DeviceContext d, HuaxiaAction action, boolean confirmed, String reason,
                            Long operator, String frame, int channel, List<HuaxiaAction.Plate> plates) {
        if (d.auxiliary()) throw CatalogErrors.invalid("辅助相机仅接收识别记录，禁止控制");
        long id = d.id();
        boolean vz = "VZ".equals(d.brand());
        boolean qy = "QY".equals(d.brand());
        if (qy && QianyiCommands.name(action)==null) throw CatalogErrors.invalid("芊熠暂不支持查询常开状态");
        if (vz && VzCommands.name(action) == null) throw CatalogErrors.invalid("臻识暂不支持车队模式");
        String commandType = d.brand()+"_"+action.name();
        boolean automatic = action == HuaxiaAction.LED && operator == null;
        if (!automatic && operator == null) throw CatalogErrors.scope();
        if (!transport.isConnected() || !d.online()) throw CatalogErrors.invalid("相机或 MQTT 服务离线");
        if (action == HuaxiaAction.CLOSE && !confirmed) throw CatalogErrors.invalid("请确认闸下无人无车后再关闸");
        if (!action.query() && action != HuaxiaAction.FLEET_OFF && version(d) == null)
            throw CatalogErrors.invalid(qy ? "请先查询芊熠道闸状态，验证通信" : vz ? "请先读取相机时间，确认下行通信正常" : "请先获取相机版本，确认设备下行通信正常");
        Instant now = Instant.now();
        String msgId = HuaxiaAction.nextId(now);
        var zone = vz && action == HuaxiaAction.LIST_ADD ? java.time.ZoneId.of(jdbc.sql(
                "SELECT timezone FROM park_project WHERE tenant_id=? AND id=? AND deleted=0 AND enabled=1")
                .params(d.tenantId(),d.projectId()).query(String.class).single()) : ZoneOffset.UTC;
        var encoded = qy ? QianyiCommands.encode(json,d,action,msgId,now,channel,frame,plates)
                : vz ? VzCommands.encode(json,d,action,msgId,now,channel,frame,plates,zone)
                : action.listCommand() ? action.encodeList(json,d.deviceSn(),msgId,now,plates)
                : action == HuaxiaAction.LED
                ? cn.iocoder.yudao.module.parkingdevice.driver.huaxia.LedFrame.transmit(json,d.deviceSn(),msgId,now,channel,frame)
                : action.encode(json,d.deviceSn(),msgId,now);
        String body = new String(encoded.payload(), StandardCharsets.UTF_8);
        LocalDateTime created = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        // Commit the audit trail before sending. The existing dispatcher expires unanswered requests.
        transactions.executeWithoutResult(tx -> {
            jdbc.sql("""
                    SELECT id FROM park_device WHERE id=? AND tenant_id=? AND project_id=? AND lane_id=?
                      AND brand=? AND enabled=1 AND deleted=0 AND online=1 AND code=?
                      AND (?=0 OR board_type=?) FOR UPDATE
                    """).params(id,d.tenantId(),d.projectId(),d.laneId(),d.brand(),d.deviceSn(),action==HuaxiaAction.LED ? 1 : 0,d.boardType()).query(Long.class).optional()
                    .orElseThrow(() -> CatalogErrors.invalid("设备状态已变化，请刷新"));
            // Device communication tests are independent of vehicle passage policies.
            if (!automatic && !jdbc.sql("""
                    SELECT id FROM park_device_command WHERE tenant_id=? AND project_id=? AND device_id=?
                      AND simulated=0 AND (command_type IN ('HX_LED','VZ_LED','QY_LED'))=? AND (status IN ('CREATED','PUBLISHED') OR created_at>?) LIMIT 1
                    """).params(d.tenantId(),d.projectId(),id,action==HuaxiaAction.LED,created.minusSeconds(1)).query(Long.class).list().isEmpty())
                throw CatalogErrors.invalid("已有指令正在处理或操作过于频繁，请稍后重试");
            jdbc.sql("""
                    INSERT INTO park_device_command(command_id,tenant_id,project_id,lane_id,device_id,operator_id,
                      command_type,reason,payload,status,simulated,created_at,attempted_at,expires_at,gate_direction)
                    VALUES (?,?,?,?,?,?,?,?,?,'CREATED',0,?,?,?,?)
                    """).params(msgId,d.tenantId(),d.projectId(),d.laneId(),id,operator,commandType,reason,
                    body,created,created,created.plusSeconds(5),action==HuaxiaAction.OPEN ? d.direction() : null).update();
            if (action.gate()) jdbc.sql("""
                    INSERT INTO park_gate_log(tenant_id,project_id,lane_id,command_id,operator_id,reason,simulated,result,operated_at)
                    VALUES (?,?,?,?,?,?,0,'CREATED',?)
                    """).params(d.tenantId(),d.projectId(),d.laneId(),msgId,operator,reason,created).update();
        });
        try {
            transport.publishOnce(encoded,now.plusSeconds(5).toEpochMilli());
        } catch (MqttException e) {
            throw CatalogErrors.invalid("下发结果未知，请查看指令回执");
        }
        jdbc.sql("""
                UPDATE park_device_command SET published_at=UTC_TIMESTAMP(3),
                  status=CASE WHEN status='CREATED' THEN 'PUBLISHED' ELSE status END
                WHERE command_id=? AND tenant_id=? AND project_id=? AND device_id=?
                """).params(msgId,d.tenantId(),d.projectId(),d.id()).update();
        store.message(d,null,"DOWN",commandType,encoded.topic(),0,null,body,null,"PUBLISHED");
        return msgId;
    }
}
