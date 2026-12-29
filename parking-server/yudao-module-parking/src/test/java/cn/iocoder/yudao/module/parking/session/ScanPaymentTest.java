package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.module.parking.payment.ScanPaymentService;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import cn.iocoder.yudao.module.parkingpayment.WechatPay;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.*;
import java.time.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class ScanPaymentTest {
    private final JdbcClient db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1"));
    private final ParkingLedger ledger=mock(ParkingLedger.class);
    private final ParkingSessionService sessions=mock(ParkingSessionService.class);
    private final WechatPay pay=mock(WechatPay.class);
    private final ScanPaymentService svc;

    ScanPaymentTest() {
        ObjectProvider<WechatPay> provider=mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(pay);
        when(pay.project()).thenReturn(2L);
        svc=new ScanPaymentService(provider,null,null,db,ledger,sessions,null,null,mock(ApplicationEventPublisher.class));
        db.sql("CREATE TABLE park_lane(id bigint,tenant_id bigint,project_id bigint,direction varchar,enabled int,deleted int,popup_seconds int)").update();
        db.sql("INSERT INTO park_lane VALUES(3,1,2,'EXIT',1,0,0)").update();
        db.sql("CREATE TABLE park_device(id bigint,tenant_id bigint,project_id bigint,lane_id bigint,position varchar,enabled int,deleted int)").update();
        db.sql("INSERT INTO park_device VALUES(4,1,2,3,'PRIMARY',1,0)").update();
        db.sql("CREATE TABLE park_session(id bigint,tenant_id bigint,project_id bigint,status varchar,last_event_id varchar,exit_device_id bigint,exit_lane_id bigint,plate_no varchar)").update();
        db.sql("INSERT INTO park_session VALUES(6,1,2,'PENDING_EXIT','evt',4,3,'ABC')").update();
        db.sql("CREATE TABLE park_order(id bigint,tenant_id bigint,project_id bigint,status varchar,due_cents bigint,paid_cents bigint,paid_at timestamp,session_id bigint,plate_no varchar)").update();
        db.sql("INSERT INTO park_order VALUES(5,1,2,'UNPAID',1200,0,null,6,'ABC')").update();
        db.sql("CREATE TABLE park_pass_record(id bigint,tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,session_id bigint,event_id varchar,plate_no varchar,direction varchar,decision varchar,historical int,popup_timeout_at timestamp,occurred_at timestamp,inner_entry_at timestamp)").update();
        db.sql("INSERT INTO park_pass_record VALUES(11,1,2,3,4,6,'evt','ABC','EXIT','PAYMENT_REQUIRED',0,NULL,CURRENT_TIMESTAMP,NULL)").update();
        db.sql("CREATE TABLE park_payment(tenant_id bigint,project_id bigint,order_id bigint,provider varchar,transaction_no varchar,amount_cents bigint,status varchar,simulated int,paid_at timestamp)").update();
        db.sql("CREATE TABLE park_wx_trade(trade_no varchar,tenant_id bigint,project_id bigint,lane_id bigint,order_id bigint,session_id bigint,event_id varchar,amount_cents bigint,payer_hash varchar,status varchar,transaction_no varchar)").update();
        db.sql("INSERT INTO park_wx_trade VALUES('T',1,2,3,5,6,'evt',1200,?,'CREATED',NULL)").param(cn.hutool.crypto.digest.DigestUtil.sha256Hex("alice")).update();
        db.sql("CREATE TABLE park_project(id bigint,tenant_id bigint,timezone varchar)").update();
        db.sql("INSERT INTO park_project VALUES(2,1,'Asia/Shanghai')").update();
        db.sql("ALTER TABLE park_lane ADD name varchar DEFAULT '南门出口'").update();
        db.sql("ALTER TABLE park_session ADD (entry_at timestamp,exit_at timestamp,active_plate varchar)").update();
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(5));
        var now=LocalDateTime.now();
        when(ledger.visit(1,2,6)).thenReturn(Optional.of(new ParkingLedger.Visit(6,1,2,"ABC","PENDING_EXIT","TEMPORARY",1L,7L,now.minusHours(1),3L,4L,null,"evt",false)));
        when(ledger.orderById(1,2,5)).thenReturn(Optional.of(new ParkingLedger.Order(5,1,2,6,"ABC",1L,"UNPAID",1200,0,1200,0,now,null)));
    }

    @Test void exitDetailsMatchTheVisitAndRemainAvailableAfterExit() {
        var real=new ParkingLedger(db);

        db.sql("UPDATE park_session SET entry_at='2026-12-27 01:00:00',active_plate='ABC',last_event_id='scan-9'").update();
        db.sql("UPDATE park_pass_record SET event_id='scan-9',occurred_at='2026-12-27 03:00:00'").update();
        var open=real.exitDetails(1,2,3,"ABC",null).orElseThrow();
        assertEquals("南门出口",open.laneName());
        assertEquals(2,Duration.between(open.entryAt(),open.observedAt()).toHours());
        assertTrue(real.exitDetails(2,2,3,"ABC",null).isEmpty());
        db.sql("UPDATE park_session SET active_plate=null,status='EXITED',exit_at='2026-12-27 03:01:00'").update();
        var scan=new ParkingLedger.Scan(9,1,2,4,3,"EXIT","HX",open.observedAt(),null,"ABC","PENDING_EXIT");
        var closed=real.exitDetails(1,2,3,"ABC",scan).orElseThrow();
        assertEquals(open.entryAt(),closed.entryAt());
        assertEquals(open.observedAt().plusMinutes(1),closed.exitAt());
    }

    @Test void lanePaymentDetailsFollowTheCurrentOrderSession() {
        var real=new ParkingLedger(db);
        db.sql("UPDATE park_session SET entry_at='2026-12-27 01:00:00'").update();
        db.sql("UPDATE park_pass_record SET occurred_at='2026-12-27 03:10:05'").update();
        db.sql("INSERT INTO park_session(id,tenant_id,project_id,status,plate_no,entry_at) VALUES(7,1,2,'EXITED','ABC','2026-12-20 01:00:00')").update();
        var bill=real.popupBill(1,2,3).orElseThrow();
        assertEquals(5,bill.orderId());
        assertEquals("南门出口",bill.laneName());
        assertEquals("Asia/Shanghai",bill.timezone());
        assertEquals(7805,Duration.between(bill.entryAt(),bill.observedAt()).toSeconds());
        assertTrue(real.popupBill(2,2,3).isEmpty());
    }

    @Test void onlyCurrentPopupAndNoGateOnLatePayment() {
        var real=new ParkingLedger(db);
        assertEquals(1200,real.popupBill(1,2,3).orElseThrow().dueCents());
        db.sql("UPDATE park_pass_record SET popup_timeout_at=CURRENT_TIMESTAMP").update();
        assertTrue(real.popupBill(1,2,3).isEmpty());
        db.sql("UPDATE park_pass_record SET popup_timeout_at=NULL").update();
        db.sql("INSERT INTO park_pass_record VALUES(12,1,2,3,4,NULL,'next',NULL,'EXIT','NO_PLATE',0,NULL,CURRENT_TIMESTAMP,NULL)").update();
        assertTrue(real.popupBill(1,2,3).isEmpty());
        settle(1200);
        assertEquals("PAID",svc.status("T"));
        verifyNoInteractions(sessions);
    }

    private void settle(long amount) {
        when(pay.verify("s","t","n","sig","body")).thenReturn(new WechatPay.Receipt("T","wx1","alice",amount));
        svc.notify(null,"s","t","n","sig","body");
    }

    @Test void amountMismatchAndReplay() {
        assertThrows(ServiceException.class,()->settle(1));
        assertEquals("CREATED",svc.status("T"));
        settle(1200);
        settle(1200);
        assertEquals(1,db.sql("SELECT COUNT(*) FROM park_payment").query(Integer.class).single());
        verify(sessions,times(1)).afterPayment(any(),any());
    }
}
