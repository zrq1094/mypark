package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.module.parking.billing.*;
import cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService.Settings;
import cn.iocoder.yudao.module.parking.image.ParkingImageService;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.*;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.service.DeviceCommandService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InnerParkingTest {
    final JdbcClient db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1"));
    final ParkingLedger ledger=spy(new ParkingLedger(db));
    final ObjectMapper json=new ObjectMapper();
    final DeviceCommandService commands=mock(DeviceCommandService.class);
    final LaneGateRules rules=mock(LaneGateRules.class);
    final ParkingSessionService service=new ParkingSessionService(ledger,null,rules,mock(ParkingImageService.class),
            new BillingEngine(),null,commands,json,mock(ApplicationEventPublisher.class));
    final FeeRule outer=new FeeRule(10,0,false,500,200,0,900);
    final FeeRule inner=new FeeRule(20,0,false,300,100,0,900);

    void setup(boolean enabled,boolean here) {
        db.sql("CREATE TABLE park_project AS SELECT 1 tenant_id,2 id,10 capacity,1 enabled,0 deleted,CAST(? AS BIGINT) inner_rule_id,? inner_collect_here")
                .params(enabled?2L:null,here).update();
        db.sql("CREATE TABLE park_area(id bigint,tenant_id bigint,project_id bigint,area_kind varchar)").update();
        db.sql("INSERT INTO park_area VALUES(1,1,2,'OUTER'),(2,1,2,'INNER')").update();
        db.sql("CREATE TABLE park_lane(id bigint,tenant_id bigint,project_id bigint,area_id bigint,direction varchar,enabled int,deleted int,entry_on_open_reply int,exit_on_open_reply int)").update();
        db.sql("INSERT INTO park_lane VALUES(1,1,2,1,'ENTRY',1,0,1,1),(2,1,2,2,'ENTRY',1,0,1,1),(3,1,2,2,'EXIT',1,0,1,1),(4,1,2,1,'EXIT',1,0,1,1)").update();
        db.sql("""
            CREATE TABLE park_session(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,
            plate_no varchar,active_plate varchar GENERATED ALWAYS AS (plate_no),status varchar,vehicle_type varchar,
            rule_version_id bigint,entry_lane_id bigint,entry_at timestamp,exit_lane_id bigint,exit_device_id bigint,
            command_id varchar,last_event_id varchar,monthly_overflow boolean,exit_at timestamp)
            """).update();
        db.sql("""
            CREATE TABLE park_pass_record(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,
            device_id bigint,lane_id bigint,session_id bigint,event_id varchar,event_type varchar,direction varchar,
            plate_no varchar,vehicle_type varchar,historical int,decision varchar,occurred_at timestamp,inner_area_id bigint,inner_entry_at timestamp)
            """).update();
        db.sql("""
            CREATE TABLE park_inner_stay(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,
            session_id bigint,area_id bigint,rule_version_id bigint,collect_here boolean,prior_credit bigint,settled_cents bigint default 0,duration_seconds bigint,
            entry_at timestamp,exit_at timestamp,entry_pass_id bigint,exit_pass_id bigint,pending_command varchar,pending_until timestamp)
            """).update();
        db.sql("CREATE TABLE park_coupon_record(id bigint,tenant_id bigint,project_id bigint,active_order bigint,state varchar)").update();
        db.sql("CREATE TABLE park_wx_trade(trade_no varchar,tenant_id bigint,project_id bigint,order_id bigint,status varchar,expires_at timestamp)").update();
        db.sql("""
            CREATE TABLE park_order(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,session_id bigint unique,
            plate_no varchar,rule_version_id bigint,status varchar,original_cents bigint,discount_cents bigint,
            paid_cents bigint default 0,due_cents bigint,calculated_at timestamp,paid_at timestamp)
            """).update();
        db.sql("""
            CREATE TABLE park_device_command(tenant_id bigint,project_id bigint,command_id varchar,plate_no varchar,
            lane_id bigint,device_id bigint,event_id varchar,status varchar,command_type varchar,simulated int,replied_at timestamp)
            """).update();
        db.sql("CREATE TABLE park_exception(tenant_id bigint,project_id bigint,device_id bigint,lane_id bigint,session_id bigint,event_id varchar,plate_no varchar,reason varchar,occurred_at timestamp)").update();
        doReturn(Optional.of(outer)).when(ledger).vehicleRule(eq(1L),eq(2L),eq("TEST"),eq("TEMPORARY"),any());
        doReturn(Optional.of(inner)).when(ledger).effectiveRule(eq(1L),eq(2L),eq(2L),any());
        doReturn(Optional.of(inner)).when(ledger).rule(1,2,20);
        doReturn(Optional.of(outer)).when(ledger).rule(1,2,10);
        doReturn(Optional.empty()).when(ledger).lastExpiry(anyLong(),anyLong(),anyString(),any());
        doReturn("TEMPORARY").when(ledger).vehicleType(anyLong(),anyLong(),anyString(),any());
        doReturn(new Settings(90,"湘",true,2,0,0,false,24,false,false,true,false,true,"TEMP")).when(ledger).settings(1,2);
        when(rules.resolve(anyLong(),anyLong(),anyLong(),any(),any())).thenReturn(LaneGateRules.Mode.AUTO);
        when(commands.enqueueLaneOpen(any(),anyString(),any())).thenAnswer(i->"cmd"+((DeviceEvent)i.getArgument(0)).eventId());
    }

    int sequence;
    DeviceEvent read(int lane) {
        var d=new DeviceContext(lane,1,2,lane,"SN"+lane,"HX","","1.21","",lane<3?"ENTRY":"EXIT",true,true,true);
        var event=new DeviceEvent(d,"read"+(++sequence),EventType.PLATE_RECOGNITION,Instant.now(),false,json.createObjectNode().put("plateNo","TEST"));
        service.onDeviceEvent(event);
        return event;
    }

    void reply(DeviceEvent event,Instant at) {
        var d=event.device();
        var cmd="cmd"+event.eventId();
        db.sql("INSERT INTO park_device_command VALUES(1,2,?,'TEST',?,?,?,'EXECUTED','HX_OPEN',0,?)")
                .params(cmd,d.laneId(),d.id(),event.eventId(),ParkingLedger.utc(at)).update();
        service.onDeviceEvent(new DeviceEvent(d,cmd,EventType.COMMAND_REPLY,at,false,json.createObjectNode()));
    }

    ParkingLedger.Visit visit() { return ledger.active(1,2,"TEST").orElseThrow(); }
    ParkingLedger.Order order() { return ledger.orderByVisit(visit()).orElseThrow(); }

    @Test void pausedWallClockPeriodsDoNotShiftOrRestartFirstHour() {
        var rule=new FeeRule(1,0,false,0,0,0,0,"PERIODS",
                "[{\"start\":\"00:00\",\"firstHourCents\":100,\"laterHourCents\":50,\"maxCents\":0},"
                +"{\"start\":\"12:00\",\"firstHourCents\":400,\"laterHourCents\":200,\"maxCents\":0}]","UTC");
        var start=Instant.parse("2026-12-01T11:00:00Z");
        var pauses=List.of(new BillingEngine.Pause(start.plusSeconds(600),start.plusSeconds(1800)),
                new BillingEngine.Pause(start.plusSeconds(2400),start.plusSeconds(4800)));
        var quote=new BillingEngine().quote(rule,start,start.plusSeconds(5400),0,0,false,pauses);
        assertEquals(1800,quote.durationSeconds());
        assertEquals(500,quote.dueCents());
    }

    @Test void innerRequiresOuterAndCannotBeBypassedOrOpenedTwice() {
        setup(true,false);
        read(2);
        verifyNoInteractions(commands);
        read(1);
        ledger.confirm(visit(),true,Instant.now());
        var enter=read(2);
        reply(enter,Instant.now());
        read(2);
        read(4);
        assertEquals(1,ledger.stays(visit()).size());
        assertEquals("IN_PARK",visit().status());
        assertTrue(ledger.orderByVisit(visit()).isEmpty());
        verify(commands,times(2)).enqueueLaneOpen(any(),anyString(),any());
    }

    @Test void combined() { cycle(true,false,800); }
    @Test void disabled() { cycle(false,false,700); }
    @Test void separate() { cycle(true,true,500); }

    void cycle(boolean enabled,boolean here,long expected) {
        setup(enabled,here);
        var now=Instant.now();
        read(1);
        ledger.confirm(visit(),true,now);
        db.sql("UPDATE park_session SET entry_at=?").param(ParkingLedger.utc(now.minusSeconds(5100))).update();
        var enter=read(2);
        assertNull(ledger.stays(visit()).getFirst().entryAt());
        reply(enter,now.minusSeconds(3000));
        assertNotNull(ledger.stays(visit()).getFirst().entryAt());
        db.sql("UPDATE park_project SET inner_rule_id=NULL").update();
        var leave=read(3);
        if (here) {
            assertEquals(300,order().dueCents());
            db.sql("UPDATE park_order SET paid_cents=300,due_cents=0,status='PAID',paid_at=CURRENT_TIMESTAMP").update();
            ledger.setExitCommand(visit(),"cmdread3");
            db.sql("UPDATE park_pass_record SET decision='PENDING_EXIT' WHERE lane_id=3").update();
        } else assertTrue(ledger.orderByVisit(visit()).isEmpty());
        reply(leave,Instant.now());
        assertEquals("IN_PARK",visit().status());
        assertNotNull(ledger.stays(visit()).getFirst().exitAt());
        assertTrue(db.sql("SELECT duration_seconds FROM park_inner_stay").query(Long.class).single()>=3000);
        assertNotNull(db.sql("SELECT inner_entry_at FROM park_pass_record WHERE lane_id=3").query(java.time.LocalDateTime.class).single());
        read(4);
        assertEquals(expected,order().dueCents());
        assertEquals(1,db.sql("SELECT COUNT(*) FROM park_session").query(Integer.class).single());
        assertEquals(4,db.sql("SELECT COUNT(*) FROM park_pass_record WHERE session_id=1").query(Integer.class).single());
    }
}
