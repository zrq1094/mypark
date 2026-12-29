package cn.iocoder.yudao.module.parking.payment;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.device.service.CameraLedService;
import cn.iocoder.yudao.module.parking.monitor.realtime.ParkingSignal;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DeskChargeService {
    private final ProjectAccess access;
    private final ParkingLedger ledger;
    private final DeviceStore devices;
    private final LaneGateRules rules;
    private final ParkingSessionService sessions;
    private final CameraLedService led;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    public enum Action { CASH, WAIVE, REPLAY, CANCEL }
    public record Request(@Positive long projectId, @Positive long laneId, @Positive long deviceId,
                          @Positive long passageId, @Positive long orderId, @NotBlank @Size(max=24) String plateNo,
                          @PositiveOrZero long dueCents, @NotNull Action action) {}

    @Transactional
    public String handle(Request form) {
        var scope = access.current();
        long project=form.projectId(), tenant=scope.tenantId(), lane=form.laneId();
        scope.require(project);
        long operator=SecurityFrameworkUtils.getLoginUserId();
        ledger.lockProject(tenant,project).orElseThrow(CatalogErrors::notFound);
        var order=ledger.orderById(tenant,project,form.orderId()).orElseThrow(CatalogErrors::notFound);
        var visit=ledger.visit(tenant,project,order.sessionId()).orElseThrow(CatalogErrors::notFound);
        if (!"UNPAID".equals(order.status()) || order.dueCents()!=form.dueCents()
                || !order.plateNo().equals(form.plateNo()) || !visit.plateNo().equals(order.plateNo())
                || !"PENDING_EXIT".equals(visit.status()) || visit.commandId()!=null
                || !Long.valueOf(lane).equals(visit.exitLaneId()) || !Long.valueOf(form.deviceId()).equals(visit.exitDeviceId()))
            throw CatalogErrors.invalid("车辆、金额或订单状态已变化，请刷新后核对");
        var device=devices.byId(form.deviceId()).filter(d -> d.tenantId()==tenant && d.projectId()==project
                && d.laneId()==lane && d.enabled() && (form.action()==Action.CANCEL || d.online()) && "EXIT".equals(d.direction()))
                .orElseThrow(() -> CatalogErrors.invalid("出口设备离线或绑定已变化"));
        // Bind the click to the exact last recognition, even if a newer read has the same plate.
        boolean current=jdbc.sql("""
                SELECT id=? AND device_id=? AND session_id=? AND event_id=? AND plate_no=?
                    AND direction='EXIT' AND decision='PAYMENT_REQUIRED' AS valid_row
                FROM park_pass_record WHERE tenant_id=? AND project_id=? AND lane_id=? AND historical=0
                ORDER BY id DESC LIMIT 1 FOR UPDATE
                """).params(form.passageId(),device.id(),visit.id(),visit.lastEventId(),visit.plateNo(),tenant,project,lane)
                .query(Boolean.class).optional().orElse(false);
        if (!current) throw CatalogErrors.invalid("出口当前车辆已变化，请核对最新识别记录");
        if (form.action()!=Action.REPLAY) ledger.requireNoTrade(tenant,project,order.id());
        if (order.dueCents()==0 && (form.action()==Action.CASH || !ledger.reserved(tenant,project,order.id())))
            throw CatalogErrors.invalid("全额抵扣后请核对车辆，使用免费放行");
        if (form.action()==Action.CANCEL) {
            ledger.finishCoupon(tenant,project,order.id(),false);
            if (!ledger.settings(tenant,project).cancelAllowed()) throw CatalogErrors.invalid("当前车场禁止取消收费");
            // The project lock serializes this transition with settlement and recognition.
            // Retain any earlier receipts when cancelling only a supplemental balance.
            int changed=jdbc.sql("""
                    UPDATE park_order SET status=CASE WHEN paid_at IS NULL AND paid_cents=0 THEN 'CANCELLED' ELSE 'PAID' END,
                        discount_cents=CASE WHEN paid_at IS NULL AND paid_cents=0 THEN 0 ELSE discount_cents END,due_cents=0
                    WHERE tenant_id=? AND project_id=? AND id=? AND status='UNPAID' AND due_cents=?
                    """).params(tenant,project,order.id(),order.dueCents()).update();
            if (changed!=1) throw CatalogErrors.invalid("订单已变化，请刷新后重试");
            int restored=jdbc.sql("""
                    UPDATE park_session SET status=CASE WHEN entry_at IS NULL THEN 'CANCELLED' ELSE 'IN_PARK' END,
                        exit_lane_id=NULL,exit_device_id=NULL,exit_at=NULL
                    WHERE tenant_id=? AND project_id=? AND id=? AND last_event_id=? AND command_id IS NULL
                      AND status='PENDING_EXIT' AND exit_at IS NULL
                    """).params(tenant,project,visit.id(),visit.lastEventId()).update();
            if (restored!=1) throw CatalogErrors.invalid("停车记录已变化，请刷新后重试");
            // Repeated reads of this visit, including lane changes, must not pair as completed exits.
            jdbc.sql("""
                    UPDATE park_pass_record SET decision='CHARGE_CANCELLED',manual_operator_id=?,
                        manual_remark=COALESCE(manual_remark,?)
                    WHERE tenant_id=? AND project_id=? AND session_id=? AND direction='EXIT'
                      AND historical=0 AND decision='PAYMENT_REQUIRED'
                    """).params(operator,"取消收费 "+order.dueCents()+" 分",tenant,project,visit.id()).update();
            events.publishEvent(new ParkingSignal("ORDER_CANCELLED",tenant,project,lane,false));
            return visit.entryAt()==null ? "CANCELLED" : "IN_PARK";
        }
        if (form.action()==Action.REPLAY) {
            Long seconds=visit.entryAt()==null ? null : Duration.between(visit.entryAt(),order.calculatedAt()).getSeconds();
            return led.replayCharge(device,visit.plateNo(),order.dueCents(),seconds,operator);
        }
        if (device.simulator()) throw CatalogErrors.invalid("模拟相机请使用模拟付款");
        Instant now=Instant.now();
        String type=ledger.vehicleType(tenant,project,visit.plateNo(),now);
        if (visit.monthlyOverflow() && !"BLACKLIST".equals(type)) type="TEMPORARY";
        if (rules.resolve(tenant,project,lane,visit.monthlyOverflow()?null:visit.plateNo(),type)==LaneGateRules.Mode.DENY
                || (visit.entryAt()==null && rules.missing(tenant,project,lane,visit.plateNo(),type).noEntryMode()==LaneGateRules.Missing.DENY))
            throw CatalogErrors.invalid("当前车道规则禁止放行");
        ledger.finishCoupon(tenant,project,order.id(),true);
        boolean cash=form.action()==Action.CASH;
        int updated=jdbc.sql("""
                UPDATE park_order SET status='PAID',paid_cents=paid_cents+?,discount_cents=discount_cents+?,
                    due_cents=0,paid_at=? WHERE tenant_id=? AND project_id=? AND id=? AND status='UNPAID' AND due_cents=?
                """).params(cash?order.dueCents():0,cash?0:order.dueCents(),ParkingLedger.utc(now),tenant,project,
                order.id(),order.dueCents()).update();
        if (updated!=1) throw CatalogErrors.invalid("订单已变化，请勿重复操作");
        if (cash) jdbc.sql("""
                INSERT INTO park_payment(tenant_id,project_id,order_id,provider,transaction_no,amount_cents,status,
                    simulated,operator_id,paid_at) VALUES(?,?,?,'CASH',?,?,'SUCCESS',0,?,?)
                """).params(tenant,project,order.id(),"cash-"+UUID.randomUUID(),order.dueCents(),operator,ParkingLedger.utc(now)).update();
        String command=sessions.releaseChargedVehicle(device,visit,type,operator,form.action().name());
        jdbc.sql("""
                INSERT INTO park_desk_release(passage_id,tenant_id,project_id,session_id,order_id,operator_id,
                    method,amount_cents,command_id,released_at) VALUES(?,?,?,?,?,?,?,?,?,?)
                """).params(form.passageId(),tenant,project,visit.id(),order.id(),operator,form.action().name(),
                order.dueCents(),command,ParkingLedger.utc(now)).update();
        events.publishEvent(new ParkingSignal("ORDER_SETTLED",tenant,project,lane,false));
        return command;
    }
}
