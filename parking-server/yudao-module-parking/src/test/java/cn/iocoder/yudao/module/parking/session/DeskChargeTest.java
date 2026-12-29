package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.device.service.CameraLedService;
import cn.iocoder.yudao.module.parking.payment.DeskChargeService;
import cn.iocoder.yudao.module.parking.payment.DeskChargeService.*;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.*;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeskChargeTest {
    @Test void cancel() { run(Action.CANCEL); }
    @Test void cash() { run(Action.CASH); }
    @Test void waive() { run(Action.WAIVE); }
    @Test void replay() { run(Action.REPLAY); }
    void run(Action action) {
        var db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:desk"+action+";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_order(id bigint,tenant_id bigint,project_id bigint,status varchar,due_cents bigint,paid_cents bigint,discount_cents bigint,paid_at timestamp)").update();
        db.sql("INSERT INTO park_order VALUES(5,1,2,'UNPAID',1200,0,0,null)").update();
        db.sql("CREATE TABLE park_pass_record(id bigint,tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,session_id bigint,event_id varchar,plate_no varchar,direction varchar,decision varchar,historical int)").update();
        db.sql("INSERT INTO park_pass_record VALUES(11,1,2,3,4,6,'evt','ABC','EXIT','PAYMENT_REQUIRED',0)").update();
        db.sql("CREATE TABLE park_payment(tenant_id bigint,project_id bigint,order_id bigint,provider varchar,transaction_no varchar,amount_cents bigint,status varchar,simulated int,operator_id bigint,paid_at timestamp)").update();
        db.sql("CREATE TABLE park_desk_release(passage_id bigint primary key,tenant_id bigint,project_id bigint,session_id bigint,order_id bigint,operator_id bigint,method varchar,amount_cents bigint,command_id varchar,released_at timestamp)").update();
        db.sql("ALTER TABLE park_pass_record ADD manual_operator_id bigint").update();
        db.sql("ALTER TABLE park_pass_record ADD manual_remark varchar").update();
        db.sql("CREATE TABLE park_session(id bigint,tenant_id bigint,project_id bigint,status varchar,entry_at timestamp,exit_at timestamp,exit_lane_id bigint,exit_device_id bigint,command_id varchar,last_event_id varchar)").update();
        db.sql("INSERT INTO park_session VALUES(6,1,2,'PENDING_EXIT',CURRENT_TIMESTAMP,NULL,3,4,NULL,'evt')").update();
        var access=mock(ProjectAccess.class);
        var ledger=mock(ParkingLedger.class);
        when(ledger.settings(1,2)).thenReturn(new cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService.Settings(
                90,"湘",true,0,5,3,false,24,false,false,true,true,false,"TEMP"));
        var devices=mock(DeviceStore.class);
        var rules=mock(LaneGateRules.class);
        var sessions=mock(ParkingSessionService.class);
        var led=mock(CameraLedService.class);
        var svc=new DeskChargeService(access,ledger,devices,rules,sessions,led,db,mock(ApplicationEventPublisher.class));
        var now=LocalDateTime.now();
        var visit=new ParkingLedger.Visit(6,1,2,"ABC","PENDING_EXIT","TEMPORARY",1L,7L,now.minusMinutes(61),3L,4L,null,"evt",false);
        var order=new ParkingLedger.Order(5,1,2,6,"ABC",1L,"UNPAID",1200,0,1200,0,now,null);
        var camera=new DeviceContext(4,1,2,3,"SN","QY","","4.23","","EXIT",true,true,false,"FK");
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(5));
        when(ledger.orderById(1,2,5)).thenReturn(Optional.of(order));
        when(ledger.visit(1,2,6)).thenReturn(Optional.of(visit));
        when(devices.byId(4)).thenReturn(Optional.of(camera));
        when(ledger.vehicleType(eq(1L),eq(2L),eq("ABC"),any())).thenReturn("TEMPORARY");
        when(rules.resolve(1,2,3,"ABC","TEMPORARY")).thenReturn(LaneGateRules.Mode.AUTO);
        when(sessions.releaseChargedVehicle(camera,visit,"TEMPORARY",7,action.name())).thenReturn("cmd");
        try (var auth=mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            assertThrows(RuntimeException.class,()->svc.handle(new Request(2,3,4,10,5,"ABC",1200,action)));
            var req=new Request(2,3,4,11,5,"ABC",1200,action);
            if (action==Action.CANCEL) {
                var allowed=ledger.settings(1,2);
                when(ledger.settings(1,2)).thenReturn(new cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService.Settings(
                        90,"湘",false,0,5,3,false,24,false,false,true,true,false,"TEMP"));
                assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,()->svc.handle(req));
                assertEquals(1200,db.sql("SELECT due_cents FROM park_order").query(Integer.class).single());
                when(ledger.settings(1,2)).thenReturn(allowed);
            }
            svc.handle(req);
            if(action==Action.CANCEL) {
                assertEquals("IN_PARK",db.sql("SELECT status FROM park_session WHERE exit_lane_id IS NULL AND exit_device_id IS NULL AND entry_at IS NOT NULL").query(String.class).single());
                assertEquals("CANCELLED",db.sql("SELECT status FROM park_order WHERE due_cents=0").query(String.class).single());
                assertEquals("CHARGE_CANCELLED",db.sql("SELECT decision FROM park_pass_record WHERE manual_operator_id=7").query(String.class).single());
                assertThrows(RuntimeException.class,()->svc.handle(req));
                assertEquals(0,db.sql("SELECT COUNT(*) FROM park_payment").query(Integer.class).single());
                verifyNoInteractions(sessions,led);
            } else if(action==Action.REPLAY) {
                verify(led).replayCharge(camera,"ABC",1200,3660L,7);
                verifyNoInteractions(sessions);
                assertEquals(1200,db.sql("SELECT due_cents FROM park_order").query(Integer.class).single());
            } else {
                assertThrows(RuntimeException.class,()->svc.handle(req));
                assertEquals(action.name(),db.sql("SELECT method FROM park_desk_release").query(String.class).single());
                assertEquals(action==Action.CASH?1:0,db.sql("SELECT COUNT(*) FROM park_payment").query(Integer.class).single());
                assertEquals(1200,db.sql("SELECT paid_cents+discount_cents FROM park_order WHERE due_cents=0").query(Integer.class).single());
                verify(sessions).releaseChargedVehicle(camera,visit,"TEMPORARY",7,action.name());
            }
        }
    }
}
