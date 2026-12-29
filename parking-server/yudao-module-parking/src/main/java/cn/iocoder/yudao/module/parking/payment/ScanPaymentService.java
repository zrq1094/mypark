package cn.iocoder.yudao.module.parking.payment;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.monitor.realtime.ParkingSignal;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService.Binding;
import cn.iocoder.yudao.module.parkingpayment.WechatPay;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ScanPaymentService {
    private final ObjectProvider<WechatPay> provider;
    private final WechatSettings settings;
    private final StringRedisTemplate redis;
    private final JdbcClient db;
    private final ParkingLedger ledger;
    private final ParkingSessionService sessions;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;
    private static final String PREFIX="parking:scan:offer:";

    private record Offer(long tenant,long project,long lane,long revision,String identity,Binding bill) {}
    private record Trade(String tradeNo,long tenantId,long projectId,long laneId,long orderId,long sessionId,
                         String eventId,long amountCents,String payerHash,String status,String transactionNo) {}

    public String offer(String token,String laneKey,String identity,Binding bill) {
        if (!identity.startsWith("wx:") || bill.dueCents()==null || bill.dueCents()<=0) return null;
        var lane=token==null ? ledger.exitLane(laneKey).orElseThrow(CatalogErrors::notFound)
                : ledger.scan(token,false).map(s->new ParkingLedger.ScanLane(s.tenantId(),s.projectId(),s.laneId()))
                        .orElseThrow(CatalogErrors::notFound);
        long revision=settings.revision(lane.tenantId(),lane.projectId());
        if (settings.payment(lane.tenantId(),lane.projectId())==null) return null;
        String ticket=UUID.randomUUID().toString().replace("-","");
        try {
            redis.opsForValue().set(PREFIX+ticket,json.writeValueAsString(
                    new Offer(lane.tenantId(),lane.projectId(),lane.laneId(),revision,identity,bill)),Duration.ofMinutes(3));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw CatalogErrors.invalid("暂时无法生成支付凭据");
        }
        return ticket;
    }

    public Map<String,String> pay(String ticket) {
        String data=redis.opsForValue().get(PREFIX+ticket);
        if (data==null) throw CatalogErrors.invalid("支付凭据已过期，请重新扫码");
        Offer offer;
        try { offer=json.readValue(data,Offer.class); }
        catch (Exception e) { throw CatalogErrors.invalid("支付凭据异常，请重新扫码"); }
        String openId=offer.identity().split(":",3)[2];
        Instant expires=Instant.now().plusSeconds(300);
        var pay=transactions.execute(tx->{
            reserve(ticket,offer,openId,expires);
            var client=settings.payment(offer.tenant(),offer.project());
            if (client==null) throw CatalogErrors.invalid("当前车场未开通微信支付");
            return client;
        });
        // No external call while holding the project lock.
        try {
            return pay.prepay(ticket,openId,offer.bill().dueCents(),expires);
        } catch (RuntimeException e) {
            throw CatalogErrors.invalid("微信下单未确认，请勿重复付款，请联系岗亭核对");
        }
    }

    private void reserve(String ticket,Offer offer,String openId,Instant expires) {
        long t=offer.tenant(),p=offer.project(),l=offer.lane();
        ledger.lockProject(t,p).orElseThrow(CatalogErrors::notFound);
        if (offer.revision()!=settings.revision(t,p)) throw CatalogErrors.invalid("收款配置已变更，请重新扫码");
        if (db.sql("SELECT id FROM park_lane WHERE tenant_id=? AND project_id=? AND id=? AND direction='EXIT' AND enabled=1 AND deleted=0 FOR UPDATE")
                .params(t,p,l).query(Long.class).optional().isEmpty()) throw CatalogErrors.notFound();
        var current=sessions.currentBill(t,p,l,offer.identity(),true);
        var shown=offer.bill();
        if (!Objects.equals(current.plate(),shown.plate()) || !current.source().equals(shown.source())
                || !Objects.equals(current.dueCents(),shown.dueCents()) || current.orderId()==null
                || (shown.orderId()!=null && !shown.orderId().equals(current.orderId()))
                || !"PAYMENT_REQUIRED".equals(current.decision()))
            throw CatalogErrors.invalid("车辆或金额已变化，请重新扫码");
        var order=ledger.orderById(t,p,current.orderId()).orElseThrow(CatalogErrors::notFound);
        var visit=ledger.visit(t,p,order.sessionId()).orElseThrow(CatalogErrors::notFound);
        if (!"UNPAID".equals(order.status()) || order.dueCents()!=shown.dueCents()
                || !Set.of("IN_PARK","PENDING_EXIT").contains(visit.status()))
            throw CatalogErrors.invalid("订单状态已变化，请重新扫码");
        if (db.sql("""
                SELECT trade_no FROM park_wx_trade WHERE tenant_id=? AND project_id=? AND order_id=?
                  AND (status='REVIEW' OR (status='CREATED' AND expires_at>UTC_TIMESTAMP(3))) LIMIT 1 FOR UPDATE
                """).params(t,p,order.id()).query(String.class).optional().isPresent())
            throw CatalogErrors.invalid("该订单已经发起支付，请先核对付款结果");
        db.sql("""
                INSERT INTO park_wx_trade(trade_no,tenant_id,project_id,lane_id,order_id,session_id,event_id,
                    amount_cents,payer_hash,status,expires_at,created_at) VALUES(?,?,?,?,?,?,?,?,?,'CREATED',?,UTC_TIMESTAMP(3))
                """).params(ticket,t,p,l,order.id(),visit.id(),visit.lastEventId(),order.dueCents(),
                        DigestUtil.sha256Hex(openId),ParkingLedger.utc(expires)).update();
    }

    public String status(String ticket) {
        return db.sql("SELECT status FROM park_wx_trade WHERE trade_no=?").param(ticket)
                .query(String.class).optional().orElse("UNKNOWN");
    }

    @Transactional
    public void notify(Long projectId,String serial,String timestamp,String nonce,String signature,String body) {
        var pay=projectId==null ? provider.getObject() : settings.callback(projectId);
        var receipt=pay.verify(serial,timestamp,nonce,signature,body);
        var scope=db.sql("SELECT tenant_id FROM park_wx_trade WHERE trade_no=? AND project_id=?")
                .params(receipt.trade(),pay.project()).query(Long.class).single();
        ledger.lockProject(scope,pay.project()).orElseThrow(CatalogErrors::notFound);
        var trade=db.sql("SELECT * FROM park_wx_trade WHERE trade_no=? AND tenant_id=? AND project_id=? FOR UPDATE")
                .params(receipt.trade(),scope,pay.project()).query(Trade.class).single();
        if (!DigestUtil.sha256Hex(receipt.openId()).equals(trade.payerHash()) || receipt.cents()!=trade.amountCents()
                || (trade.transactionNo()!=null && !trade.transactionNo().equals(receipt.transaction())))
            throw CatalogErrors.invalid("交易信息不匹配");
        if (!"CREATED".equals(trade.status())) return;
        long t=trade.tenantId(),p=trade.projectId();
        var order=ledger.orderById(t,p,trade.orderId()).orElseThrow(CatalogErrors::notFound);
        var visit=ledger.visit(t,p,trade.sessionId()).orElseThrow(CatalogErrors::notFound);
        boolean matches=order.sessionId()==visit.id() && "UNPAID".equals(order.status())
                && order.dueCents()==receipt.cents() && Set.of("IN_PARK","PENDING_EXIT").contains(visit.status());
        db.sql("UPDATE park_wx_trade SET status=?,transaction_no=? WHERE trade_no=?")
                .params(matches?"PAID":"REVIEW",receipt.transaction(),trade.tradeNo()).update();
        if (!matches) {
            events.publishEvent(new ParkingSignal("PAYMENT_REVIEW",t,p,trade.laneId(),false));
            return;
        }
        var observed=db.sql("""
                SELECT v.occurred_at FROM park_pass_record v WHERE v.tenant_id=? AND v.project_id=? AND v.lane_id=?
                  AND v.session_id=? AND v.event_id=? AND v.device_id=? AND v.direction='EXIT'
                  AND v.decision='PAYMENT_REQUIRED' AND v.popup_timeout_at IS NULL
                  AND v.id=(SELECT MAX(x.id) FROM park_pass_record x WHERE x.tenant_id=v.tenant_id
                      AND x.project_id=v.project_id AND x.lane_id=v.lane_id AND x.historical=0)
                """).params(t,p,trade.laneId(),visit.id(),trade.eventId(),visit.exitDeviceId()).query(LocalDateTime.class).optional();
        if (db.sql("""
                UPDATE park_order SET status='PAID',paid_cents=paid_cents+?,due_cents=0,paid_at=?
                WHERE tenant_id=? AND project_id=? AND id=? AND status='UNPAID' AND due_cents=?
                """).params(receipt.cents(),ParkingLedger.utc(Instant.now()),t,p,order.id(),receipt.cents()).update()!=1) throw CatalogErrors.notFound();
        db.sql("""
                INSERT INTO park_payment(tenant_id,project_id,order_id,provider,transaction_no,amount_cents,status,simulated,paid_at)
                VALUES(?,?,?,'WECHAT',?,?,'SUCCESS',0,?)
                """).params(t,p,order.id(),receipt.transaction(),receipt.cents(),ParkingLedger.utc(Instant.now())).update();
        ledger.finishCoupon(t,p,order.id(),true);
        if (observed.isPresent() && Objects.equals(visit.exitLaneId(),trade.laneId())
                && "PENDING_EXIT".equals(visit.status()) && visit.commandId()==null && trade.eventId().equals(visit.lastEventId())) {
            String command=sessions.afterPayment(visit,observed.get().toInstant(ZoneOffset.UTC));
            if (command!=null) {
                ledger.setExitCommand(visit,command);
                db.sql("""
                    UPDATE park_pass_record SET decision='PENDING_EXIT' WHERE tenant_id=? AND project_id=?
                      AND device_id=? AND event_id=? AND session_id=? AND decision='PAYMENT_REQUIRED'
                    """).params(t,p,visit.exitDeviceId(),visit.lastEventId(),visit.id()).update();
            }
        }
        events.publishEvent(new ParkingSignal("PAYMENT_SUCCESS",t,p,trade.laneId(),false));
    }
}
