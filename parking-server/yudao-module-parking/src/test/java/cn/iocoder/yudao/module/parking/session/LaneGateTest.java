package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.controller.vo.CatalogRespVO;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogType;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService.Settings;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules.*;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.service.DeviceCommandService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LaneGateTest {
    final ProjectAccess access = mock(ProjectAccess.class);
    final ParkingLedger ledger = mock(ParkingLedger.class);
    { when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,false,true,true,false,"TEMP")); }
    final LaneGateRules rules = mock(LaneGateRules.class);
    final DeviceStore devices = mock(DeviceStore.class);
    final DeviceCommandService commands = mock(DeviceCommandService.class);
    final ObjectMapper mapper = new ObjectMapper();
    final DeviceContext device = new DeviceContext(3,1,2,4,"test","SIMULATOR","test","1","","ENTRY",true,true);
    final ParkingSessionService service = new ParkingSessionService(ledger,access,rules,null,null,devices,commands,mapper,
            mock(ApplicationEventPublisher.class));

    @Test void laneScanPrefersActiveWechatVisitThenCurrentPopupOnly() {
        when(ledger.exitLane("key")).thenReturn(Optional.of(new ParkingLedger.ScanLane(1,2,4)));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        String plate="A7K3M9P2无",identity="wx:app:alice";
        var at=ParkingLedger.utc(Instant.now());
        var visit=new ParkingLedger.Visit(42,1,2,plate,"PENDING_EXIT","TEMPORARY",9L,4L,
                at.minusHours(1),4L,3L,null,"previous",false);
        when(ledger.boundVehicles(1,2,cn.hutool.crypto.digest.DigestUtil.sha256Hex(identity))).thenReturn(List.of(plate));
        when(ledger.active(1,2,plate)).thenReturn(Optional.of(visit));
        when(ledger.orderByVisit(visit)).thenReturn(Optional.of(new ParkingLedger.Order(
                51,1,2,42,plate,9L,"UNPAID",500,0,500,0,at,null)));
        var observed=java.time.LocalDateTime.parse("2026-12-27T07:39:05");
        when(ledger.popupBill(1,2,4)).thenReturn(Optional.of(new ParkingLedger.ScanBill(
                "湘A12345",1200,52,"西门出口","Asia/Shanghai",observed.minusHours(25),observed)));
        when(ledger.exitDetails(1,2,4,plate,null)).thenReturn(Optional.of(new ParkingLedger.ExitDetails(
                "东门出口","Asia/Shanghai",at.minusHours(1),null,at)));
        var own=service.scanExit("key",identity);
        assertEquals("东门出口",own.laneName());
        assertEquals(3600L,own.durationSeconds());
        assertFalse(own.estimatedExit());
        assertEquals("UNPLATED",own.source());
        assertEquals(500L,own.dueCents());
        verify(ledger,never()).popupBill(anyLong(),anyLong(),anyLong());
        var popup=service.scanExit("key","wx:app:bob");
        assertEquals("LANE",popup.source());
        assertEquals("湘A12345",popup.plate());
        assertEquals(1200L,popup.dueCents());
        assertEquals("西门出口",popup.laneName());
        assertEquals("2026-12-26 14:39:05",popup.entryAt());
        assertEquals("2026-12-27 15:39:05",popup.exitAt());
        assertEquals(90000L,popup.durationSeconds());
        assertFalse(popup.estimatedExit());
        when(ledger.popupBill(1,2,4)).thenReturn(Optional.empty());
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,()->service.scanExit("key","wx:app:bob"));
        verifyNoInteractions(commands);
    }

    @Test void unplatedExitRequiresBoundVisitAndBillsBeforeOpening() {
        var camera=new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","EXIT",true,true,true,"S100");
        var now=Instant.now();
        var scan=new ParkingLedger.Scan(8,1,2,3,4,"EXIT","HX001",ParkingLedger.utc(now),null,null,null);
        var gate=new ParkingSessionService(ledger,access,rules,mock(cn.iocoder.yudao.module.parking.image.ParkingImageService.class),
                new cn.iocoder.yudao.module.parking.billing.BillingEngine(),devices,commands,mapper,mock(ApplicationEventPublisher.class));
        when(ledger.scan(eq("exit"),anyBoolean())).thenReturn(Optional.of(scan));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(devices.byId(3)).thenReturn(Optional.of(camera));
        when(ledger.latestScan(scan)).thenReturn(true);
        assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,()->gate.bind("exit","other"));
        String plate="A7K3M9P2无";
        String owner=cn.hutool.crypto.digest.DigestUtil.sha256Hex("phone");
        when(ledger.boundVehicles(scan,owner)).thenReturn(List.of(plate));
        var visit=new ParkingLedger.Visit(42,1,2,plate,"IN_PARK","TEMPORARY",9L,4L,
                ParkingLedger.utc(now.minusSeconds(1800)),null,null,null,"previous",false);
        when(ledger.active(1,2,plate)).thenReturn(Optional.of(visit));
        when(ledger.vehicleType(eq(1L),eq(2L),eq(plate),any())).thenReturn("TEMPORARY");
        var fee=new cn.iocoder.yudao.module.parking.billing.FeeRule(9,0,false,500,200,5000,900);
        when(ledger.rule(1,2,9)).thenReturn(Optional.of(fee));
        when(rules.resolve(1,2,4,plate,"TEMPORARY")).thenReturn(Mode.AUTO);
        when(ledger.decision(any())).thenReturn("PAYMENT_REQUIRED");
        var due=new ParkingLedger.Order(51,1,2,42,plate,9L,"UNPAID",500,0,500,0,ParkingLedger.utc(now),null);
        when(ledger.orderByVisit(visit)).thenReturn(Optional.empty(),Optional.of(due));
        when(ledger.exitDetails(1,2,4,plate,scan)).thenReturn(Optional.of(new ParkingLedger.ExitDetails(
                "南门出口","Asia/Shanghai",visit.entryAt(),null,null)));
        var bill=gate.bind("exit","phone");
        assertEquals("南门出口",bill.laneName());
        assertEquals(1800L,bill.durationSeconds());
        assertFalse(bill.estimatedExit());
        assertEquals(plate,bill.plate());
        assertEquals(500L,bill.dueCents());
        verify(ledger).due(eq(visit),eq(fee),eq(500L),eq(0L),eq(500L),any());
        verify(ledger).finishScan(scan,owner,plate,"PAYMENT_REQUIRED");
        verifyNoInteractions(commands);
    }

    @Test void scanFollowsLaneRulesAndRejectsReplayFromAnotherPhone() {
        var camera=new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true,true,"S100");
        var scan=new ParkingLedger.Scan(7,1,2,3,4,"ENTRY","HX001",ParkingLedger.utc(Instant.now()),null,null,null);
        when(ledger.scan(eq("token"),anyBoolean())).thenReturn(Optional.of(scan));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(devices.byId(3)).thenReturn(Optional.of(camera));
        assertThrows(RuntimeException.class,()->service.bind("token","phone"));
        verifyNoInteractions(commands);
        when(ledger.latestScan(scan)).thenReturn(true);
        when(ledger.vehicleType(eq(1L),eq(2L),anyString(),any())).thenReturn("TEMPORARY");
        when(ledger.vehicleRule(eq(1L),eq(2L),anyString(),eq("TEMPORARY"),any()))
                .thenReturn(Optional.of(mock(cn.iocoder.yudao.module.parking.billing.FeeRule.class)));
        when(rules.resolve(eq(1L),eq(2L),eq(4L),anyString(),eq("TEMPORARY"))).thenReturn(Mode.AUTO);
        when(commands.enqueueLaneOpen(any(),eq("ENTRY_TEMPORARY"),isNull())).thenReturn("open");
        when(ledger.decision(any())).thenReturn("PENDING_ENTRY");
        var gate=new ParkingSessionService(ledger,access,rules,mock(cn.iocoder.yudao.module.parking.image.ParkingImageService.class),
                null,devices,commands,mapper,mock(ApplicationEventPublisher.class));
        when(ledger.entryDetails(any())).thenReturn(java.util.Optional.of(new ParkingLedger.EntryDetails(
                "东门入口",java.time.LocalDateTime.parse("2026-12-27T07:39:05"),"Asia/Shanghai")));
        var binding=gate.bind("token","phone");
        assertEquals("东门入口",binding.laneName());
        assertEquals("2026-12-27 15:39:05",binding.scannedAt());
        assertTrue(binding.plate().matches("(?=.*[A-Z])(?=.*[0-9])[A-Z0-9]{8}无"));
        String owner=cn.hutool.crypto.digest.DigestUtil.sha256Hex("phone");
        verify(ledger).finishScan(scan,owner,binding.plate(),"PENDING_ENTRY");
        var used=new ParkingLedger.Scan(7,1,2,3,4,"ENTRY","HX001",scan.occurredAt(),owner,binding.plate(),"PENDING_ENTRY");
        when(ledger.scan(eq("token"),anyBoolean())).thenReturn(Optional.of(used));
        assertEquals(binding,gate.bind("token","phone"));
        assertThrows(RuntimeException.class,()->gate.bind("token","other"));
        verify(commands,times(1)).enqueueLaneOpen(any(),any(),any());
    }

    @Test
    void liveTemporaryVehicleFollowsLaneMode() {
        var images = mock(cn.iocoder.yudao.module.parking.image.ParkingImageService.class);
        var gate = new ParkingSessionService(ledger,access,rules,images,null,devices,commands,mapper,
                mock(ApplicationEventPublisher.class));
        var camera = new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true,true);
        var event = new DeviceEvent(camera,"video",EventType.PLATE_RECOGNITION,Instant.now(),false,
                mapper.createObjectNode().put("plateNo","TEST"));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(1,2,"TEST",event.occurredAt())).thenReturn("TEMPORARY");
        var fee = mock(cn.iocoder.yudao.module.parking.billing.FeeRule.class);
        when(ledger.vehicleRule(1,2,"TEST","TEMPORARY",event.occurredAt())).thenReturn(Optional.of(fee));
        when(rules.resolve(1,2,4,"TEST","TEMPORARY")).thenReturn(Mode.DENY, Mode.MANUAL, Mode.AUTO);
        gate.onDeviceEvent(event);
        verify(ledger).passage(event,"TEST",null,"TEMPORARY","LANE_DENIED");
        gate.onDeviceEvent(event);
        verify(ledger).passage(event,"TEST",null,"TEMPORARY","MANUAL_REQUIRED");
        verifyNoInteractions(commands);
        when(commands.enqueueLaneOpen(event,"ENTRY_TEMPORARY",null)).thenReturn("open");
        gate.onDeviceEvent(event);
        verify(ledger).begin(event,"TEST","TEMPORARY",0L,"open",false);
        verify(commands).enqueueLaneOpen(event,"ENTRY_TEMPORARY",null);
        verify(images,times(3)).attachCameraImages(event,0);
        var current = new ParkingLedger.Visit(42,1,2,"TEST","IN_PARK","TEMPORARY",0L,4L,
                ParkingLedger.utc(event.occurredAt().minusSeconds(600)),null,null,null,"previous",false);
        when(ledger.active(1,2,"TEST")).thenReturn(Optional.of(current));
        when(ledger.supersedeEntry(current)).thenReturn(true);
        gate.onDeviceEvent(event);
        verify(ledger).supersedeEntry(current);
        verify(commands,times(2)).enqueueLaneOpen(event,"ENTRY_TEMPORARY",null);
    }

    @Test void fullAndRepeatSettings() {
        var event = new DeviceEvent(device,"full",EventType.PLATE_RECOGNITION,Instant.now(),false,
                mapper.createObjectNode().put("plateNo","TEST"));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(1));
        when(ledger.reservedSpaces(1,2)).thenReturn(1L);
        when(ledger.vehicleType(1,2,"TEST",event.occurredAt())).thenReturn("TEMPORARY");
        when(rules.resolve(1,2,4,"TEST","TEMPORARY")).thenReturn(Mode.AUTO);
        when(ledger.vehicleRule(1,2,"TEST","TEMPORARY",event.occurredAt()))
                .thenReturn(Optional.of(mock(cn.iocoder.yudao.module.parking.billing.FeeRule.class)));
        service.onDeviceEvent(event);
        verify(ledger).exception(event,"TEST",null,"PARK_FULL");
        when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,false,true,false,true,"TEMP"));
        var previous = new ParkingLedger.Visit(42,1,2,"TEST","IN_PARK","TEMPORARY",0L,4L,
                ParkingLedger.utc(event.occurredAt().minusSeconds(600)),null,null,null,"previous",false);
        when(ledger.active(1,2,"TEST")).thenReturn(Optional.of(previous));
        service.onDeviceEvent(event);
        verify(ledger).exception(event,"TEST",42L,"DUPLICATE_ENTRY");
        verify(ledger,never()).supersedeEntry(any());
        verifyNoInteractions(commands);
        when(ledger.active(1,2,"TEST")).thenReturn(Optional.empty());
        when(devices.byId(3)).thenReturn(Optional.of(device));
        when(commands.enqueue(any(),any(),any(),any(),any(),any(),any())).thenReturn("cmd");
        service.onDeviceEvent(event);
        verify(ledger).begin(event,"TEST","TEMPORARY",0L,"cmd",false);
    }

    @Test void servicePlatesRequireFullMatchAndPermission() {
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(eq(1L),eq(2L),anyString(),any())).thenReturn("TEMPORARY");
        when(rules.resolve(eq(1L),eq(2L),eq(4L),anyString(),eq("TEMPORARY"))).thenReturn(Mode.AUTO);
        when(devices.byId(3)).thenReturn(Optional.of(device));
        when(commands.enqueue(any(),any(),any(),any(),any(),any(),any())).thenReturn("cmd");
        for (String plate : List.of("湘A1234警","WJ湘12345","VA12345","湘A12345","湘A警","AA12345","WJ湘1234")) {
            var event=new DeviceEvent(device,"test"+plate,EventType.PLATE_RECOGNITION,Instant.now(),false,
                    mapper.createObjectNode().put("plateNo",plate));
            when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,false,true,true,false,"TEMP"));
            service.onDeviceEvent(event);
            verify(ledger).exception(event,plate,null,"NO_FEE_RULE");
            when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,true,true,true,false,"TEMP"));
            service.onDeviceEvent(event);
            if (List.of("湘A1234警","WJ湘12345","VA12345").contains(plate))
                verify(ledger).begin(event,plate,"FREE",null,"cmd",false);
            else verify(ledger,times(2)).exception(event,plate,null,"NO_FEE_RULE");
        }
        var denied=new DeviceEvent(device,"denied",EventType.PLATE_RECOGNITION,Instant.now(),false,
                mapper.createObjectNode().put("plateNo","VA12345"));
        when(rules.resolve(1,2,4,"VA12345","TEMPORARY")).thenReturn(Mode.DENY);
        service.onDeviceEvent(denied);
        verify(ledger).exception(denied,"VA12345",null,"LANE_DENIED");
        verify(commands,times(3)).enqueue(any(),any(),any(),any(),any(),any(),any());
    }

    @Test void zeroFeeNeedsApprovalButExemptVehiclesPass() {
        var gate = new ParkingSessionService(ledger,access,rules,null,new cn.iocoder.yudao.module.parking.billing.BillingEngine(),
                devices,commands,mapper,mock(ApplicationEventPublisher.class));
        var exit=new DeviceContext(3,1,2,4,"test","SIMULATOR","test","1","","EXIT",true,true);
        var event=new DeviceEvent(exit,"zero",EventType.PLATE_RECOGNITION,Instant.now(),false,
                mapper.createObjectNode().put("plateNo","TEST"));
        var visit=new ParkingLedger.Visit(42,1,2,"TEST","IN_PARK","TEMPORARY",7L,4L,
                ParkingLedger.utc(event.occurredAt().minusSeconds(30)),null,null,null,"previous",false);
        when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,false,false,true,false,"TEMP"));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.active(1,2,"TEST")).thenReturn(Optional.of(visit));
        when(ledger.rule(1,2,7)).thenReturn(Optional.of(new cn.iocoder.yudao.module.parking.billing.FeeRule(7,600,false,500,200,3000,600)));
        when(ledger.vehicleType(eq(1L),eq(2L),eq("TEST"),any())).thenReturn("TEMPORARY","TEMPORARY","MONTHLY","FREE");
        when(rules.resolve(eq(1L),eq(2L),eq(4L),eq("TEST"),anyString())).thenReturn(Mode.AUTO);
        gate.onDeviceEvent(event);
        verify(ledger).passage(event,"TEST",42L,"TEMPORARY","MANUAL_REQUIRED");
        verifyNoInteractions(commands);
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        when(rules.pending(1,2,9)).thenReturn(new Pending(3,4,"TEST"));
        when(devices.byId(3)).thenReturn(Optional.of(exit));
        when(commands.enqueue(any(),any(),any(),any(),any(),any(),any())).thenReturn("cmd");
        try (var auth=mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            gate.approve(2,9);
        }
        verify(ledger).pendingExit(eq(visit),any(),eq("TEMPORARY"),eq("cmd"));
        gate.onDeviceEvent(event);
        gate.onDeviceEvent(event);
        verify(ledger).pendingExit(visit,event,"MONTHLY","cmd");
        verify(ledger).pendingExit(visit,event,"FREE","cmd");
    }

    @Test
    void persistenceAndMatching() {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:lane;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_project(id BIGINT,tenant_id BIGINT,deleted INT)").update();
        db.sql("CREATE TABLE park_lane(id BIGINT,tenant_id BIGINT,project_id BIGINT,deleted INT)").update();
        db.sql("CREATE TABLE park_vehicle_type(id BIGINT,tenant_id BIGINT,name VARCHAR,category VARCHAR,type_code INT,deleted INT)").update();
        db.sql("CREATE TABLE park_month_access(id BIGINT,tenant_id BIGINT,project_id BIGINT,plate_no VARCHAR,starts_at TIMESTAMP,ends_at TIMESTAMP,enabled INT,vehicle_type_id BIGINT)").update();
        db.sql("INSERT INTO park_month_access VALUES(1,1,2,'SECOND','2020-01-01','2099-12-31',1,12)").update();
        db.sql("CREATE TABLE park_vehicle(tenant_id BIGINT,project_id BIGINT,plate_no VARCHAR,vehicle_type_id BIGINT,enabled INT)").update();
        db.sql("CREATE TABLE park_lane_gate_rule(tenant_id BIGINT,project_id BIGINT,lane_id BIGINT,vehicle_type_id BIGINT,gate_mode VARCHAR,no_entry_mode VARCHAR,recent_minutes INT,minimum_cents BIGINT,operator_id BIGINT,PRIMARY KEY(tenant_id,project_id,lane_id,vehicle_type_id))").update();
        db.sql("INSERT INTO park_project VALUES(2,1,0)").update();
        db.sql("ALTER TABLE park_project ADD recent_hours INT DEFAULT 24").update();
        db.sql("ALTER TABLE park_project ADD recent_enabled BOOLEAN DEFAULT FALSE").update();
        db.sql("INSERT INTO park_lane VALUES(4,1,2,0)").update();
        db.sql("INSERT INTO park_vehicle_type VALUES(11,1,'月租车','MONTHLY',3652,0),(12,1,'月租车B','MONTHLY',3653,0)").update();
        db.sql("INSERT INTO park_vehicle VALUES(1,2,'TEST',12,1)").update();
        var catalog = mock(CatalogService.class);
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        when(catalog.get(CatalogType.LANE,4)).thenReturn(CatalogRespVO.builder().projectId(2L).direction("EXIT").build());
        var config = new LaneGateRules(access,catalog,db);
        try (var auth = mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(1L);
            config.save(new Save(4,List.of(new Change(11,Mode.DENY),new Change(12,Mode.MANUAL))));
            assertEquals("MANUAL",config.list(4).get(1).mode());
            assertEquals(Mode.AUTO,config.resolve(1,2,4,null,"TEMPORARY"));
            assertEquals(Mode.MANUAL,config.resolve(1,2,4,"SECOND","MONTHLY"));
            assertEquals(Mode.MANUAL,config.resolve(1,2,4,"TEST","MONTHLY"));
            assertEquals(Mode.DENY,config.resolve(1,2,4,"OTHER","MONTHLY"));
            assertEquals(Mode.AUTO,config.resolve(1,2,5,"TEST","MONTHLY"));
            assertEquals(Mode.AUTO,config.resolve(2,2,4,"TEST","MONTHLY"));
            assertEquals(Mode.DENY,config.resolve(1,2,4,"TEST","BLACKLIST"));
            config.save(new Save(4,List.of(new Change(12,Mode.AUTO,Missing.RECENT,10,null))));
            assertEquals(new Policy(Missing.RECENT,10,null),config.missing(1,2,4,"TEST","MONTHLY"));
            config.save(new Save(4,List.of(new Change(12,Mode.AUTO,Missing.MINIMUM,null,525L))));
            assertEquals(525L,config.list(4).get(1).minimumCents());
            assertNull(config.list(4).get(1).recentMinutes());
            config.save(new Save(4,List.of(new Change(12,Mode.AUTO,Missing.DENY,null,null))));
            db.sql("UPDATE park_project SET recent_enabled=TRUE").update();
            assertEquals(new Policy(Missing.RECENT,1440,null),config.missing(1,2,5,"TEST","MONTHLY"));
            assertEquals(Missing.DENY,config.missing(1,2,4,"TEST","MONTHLY").noEntryMode());
            assertEquals(Mode.AUTO,config.resolve(1,2,4,"TEST","MONTHLY"));
            assertEquals(Mode.DENY,config.resolve(1,2,4,"OTHER","MONTHLY"));
            db.sql("ALTER TABLE park_lane ADD direction VARCHAR DEFAULT 'EXIT'").update();
            db.sql("ALTER TABLE park_lane ADD popup_seconds INT DEFAULT 0").update();
            db.sql("ALTER TABLE park_lane ADD record_timeout_entry BOOLEAN DEFAULT FALSE").update();
            db.sql("INSERT INTO park_lane(id,tenant_id,project_id,deleted,direction) VALUES(5,1,2,0,'EXIT'),(6,1,2,0,'ENTRY'),(7,1,3,0,'EXIT')").update();
            assertEquals(2,config.apply(new Batch(4,"EXIT",List.of(4L,5L),null,false,false,12,null)));
            for(long invalid:List.of(6L,7L,99L)) {
                assertThrows(RuntimeException.class,()->config.apply(new Batch(4,"EXIT",List.of(4L,invalid),null,false,false,5,null)));
            }
            assertEquals(12,config.popupSeconds(4));
            assertEquals(12,db.sql("SELECT popup_seconds FROM park_lane WHERE id=5").query(Integer.class).single());
            config.apply(new Batch(4,"EXIT",List.of(4L,5L),List.of(new Change(11,Mode.AUTO,Missing.RECENT,12,null)),false,true,null,null));
            assertEquals("DENY",config.list(4).getFirst().mode());
            config.apply(new Batch(4,"EXIT",List.of(5L),List.of(new Change(11,Mode.MANUAL)),true,false,null,null));
            assertEquals("MANUAL",db.sql("SELECT gate_mode FROM park_lane_gate_rule WHERE lane_id=5").query(String.class).single());
            assertEquals(12,db.sql("SELECT recent_minutes FROM park_lane_gate_rule WHERE lane_id=5").query(Integer.class).single());
        }
    }

    @Test
    void denyManualAutoAndApproval() {
        var event = new DeviceEvent(device,"event",EventType.PLATE_RECOGNITION,Instant.now(),false,
                mapper.createObjectNode().put("plateNo","TEST"));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(eq(1L),eq(2L),eq("TEST"),any())).thenReturn("MONTHLY");
        when(rules.resolve(1,2,4,"TEST","MONTHLY")).thenReturn(Mode.DENY,Mode.MANUAL,Mode.AUTO,Mode.MANUAL);
        service.onDeviceEvent(event);
        verify(ledger).exception(event,"TEST",null,"LANE_DENIED");
        service.onDeviceEvent(event);
        verify(ledger).passage(event,"TEST",null,"MONTHLY","MANUAL_REQUIRED");
        verifyNoInteractions(commands);
        when(devices.byId(3)).thenReturn(Optional.of(device));
        when(commands.enqueue(any(),any(),any(),any(),any(),any(),any())).thenReturn("cmd");
        service.onDeviceEvent(event);
        verify(ledger).begin(event,"TEST","MONTHLY",null,"cmd",false);
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        when(rules.pending(1,2,9)).thenReturn(new Pending(3,4,"TEST"));
        try (var auth = mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            service.approve(2,9);
            verify(commands).enqueue(eq(device),eq(CommandType.OPEN_GATE),any(),eq(7L),eq("MANUAL_ENTRY_MONTHLY"),eq("TEST"),any());
        }
    }

    @Test
    void manualTemporaryEntryPublishesWaitWithoutOpening() {
        var publisher=mock(ApplicationEventPublisher.class);
        var desk=new ParkingSessionService(ledger,access,rules,null,null,devices,commands,mapper,publisher);
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(devices.byId(3)).thenReturn(Optional.of(device));
        when(devices.inbound(any(),anyString(),anyInt(),anyString(),anyString(),anyString())).thenReturn(true);
        when(ledger.vehicleType(eq(1L),eq(2L),eq("TEST"),any())).thenReturn("TEMPORARY");
        var fee=mock(cn.iocoder.yudao.module.parking.billing.FeeRule.class);
        when(ledger.vehicleRule(eq(1L),eq(2L),eq("TEST"),eq("TEMPORARY"),any())).thenReturn(Optional.of(fee));
        when(rules.resolve(1,2,4,"TEST","TEMPORARY")).thenReturn(Mode.MANUAL);
        try (var auth=mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            desk.manualPlate(2,4,3,"ENTRY","test","AUTO","");
        }
        verify(publisher).publishEvent(argThat((Object e) -> e instanceof
                cn.iocoder.yudao.module.parking.device.service.CameraLedService.Prompt p
                && "MANUAL_REQUIRED".equals(p.decision()) && "TEMPORARY".equals(p.type())));
        verifyNoInteractions(commands);
    }

    @Test
    void deskUsesRecognitionAndChecksEntitlements() {
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(devices.byId(3)).thenReturn(Optional.of(device));
        when(devices.inbound(any(),anyString(),anyInt(),anyString(),anyString(),anyString())).thenReturn(true);
        when(ledger.vehicleType(eq(1L),eq(2L),eq("TEST"),any())).thenReturn("MONTHLY");
        when(rules.resolve(1,2,4,"TEST","MONTHLY")).thenReturn(Mode.AUTO);
        when(commands.enqueue(any(),any(),any(),any(),any(),any(),any())).thenReturn("cmd");
        when(ledger.decision(any())).thenReturn("PENDING_ENTRY");
        try (var auth = mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            assertThrows(RuntimeException.class, () -> service.manualPlate(2,4,3,"EXIT","test","AUTO",""));
            assertThrows(RuntimeException.class, () -> service.manualPlate(2,4,3,"ENTRY","test","FREE",""));
            verifyNoInteractions(commands);
            assertEquals("PENDING_ENTRY",service.manualPlate(2,4,3,"ENTRY","test","AUTO","desk"));
            verify(ledger).begin(argThat(e -> e.data().path("remark").asText().equals("desk")),
                    eq("TEST"),eq("MONTHLY"),isNull(),eq("cmd"),eq(false));
            verify(commands).enqueue(eq(device),eq(CommandType.OPEN_GATE),any(),eq(7L),eq("MANUAL_ENTRY_MONTHLY"),eq("TEST"),any());
            var pendingExit = new ParkingLedger.Visit(42,1,2,"TEST","PENDING_EXIT","MONTHLY",null,4L,
                    ParkingLedger.utc(Instant.now().minusSeconds(60)),5L,6L,null,"old-entry",false);
            when(ledger.active(1,2,"TEST")).thenReturn(Optional.of(pendingExit));
            when(ledger.supersedeEntry(pendingExit)).thenReturn(true);
            assertEquals("PENDING_ENTRY",service.manualPlate(2,4,3,"ENTRY","test","AUTO","latest"));
            verify(ledger).supersedeEntry(pendingExit);
            verify(ledger).begin(argThat(e -> e.data().path("remark").asText().equals("latest")),
                    eq("TEST"),eq("MONTHLY"),isNull(),eq("cmd"),eq(false));
        }
    }

    @Test
    void backfillCreatesAVisitWithoutSendingDeviceEvents() {
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.entryOptions(1,2)).thenReturn(List.of(new ParkingLedger.EntryOption(3,"area",null,null)));
        Instant at = Instant.ofEpochMilli(System.currentTimeMillis()-60000);
        when(ledger.vehicleType(1,2,"TEST",at)).thenReturn("FREE");
        when(ledger.addEntry(1,2,3,null,"TEST",at,"FREE",null,false,7,"ticket")).thenReturn(42L);
        try (var auth = mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            assertEquals(42,service.addEntry(2,3,null,"test",at.toEpochMilli()," ticket "));
            assertThrows(RuntimeException.class,()->service.addEntry(2,3,9L,"test",at.toEpochMilli(),""));
            assertThrows(RuntimeException.class,()->service.addEntry(2,3,null,"test",System.currentTimeMillis()+60000,""));
            var previous = new ParkingLedger.Visit(40,1,2,"TEST","IN_PARK","FREE",null,null,
                    ParkingLedger.utc(at.plusSeconds(10)),null,null,null,"previous",false);
            when(ledger.active(1,2,"TEST")).thenReturn(Optional.of(previous));
            when(ledger.cancelUnbilledEntry(previous)).thenReturn(true);
            assertEquals(42,service.addEntry(2,3,null,"test",at.toEpochMilli(),"ticket"));
            verify(ledger).cancelUnbilledEntry(previous);
            when(ledger.conflictsWithEntry(1,2,"TEST",at)).thenReturn(true);
            assertThrows(RuntimeException.class,()->service.addEntry(2,3,null,"test",at.toEpochMilli(),""));
            verifyNoInteractions(devices,commands);
        }
    }

    @Test
    void verifiedObservationCanQuoteOrGreetButNeverOpens() {
        var publisher=mock(ApplicationEventPublisher.class);
        var images=mock(cn.iocoder.yudao.module.parking.image.ParkingImageService.class);
        var desk=new ParkingSessionService(ledger,access,rules,images,null,devices,commands,mapper,publisher);
        var exit=new DeviceContext(3,1,2,4,"QY001","QY","","4.23","","EXIT",true,true,false,"FK");
        var event=new DeviceEvent(exit,"video",EventType.PLATE_RECOGNITION,Instant.now(),false,
                mapper.createObjectNode().put("exitPlatePrompt",true).put("plateNo","TEST"),true);
        when(commands.manualGateReady(exit)).thenReturn(true);
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(1,2,"TEST",event.occurredAt())).thenReturn("MONTHLY","TEMPORARY");
        when(rules.resolve(eq(1L),eq(2L),eq(4L),eq("TEST"),any())).thenReturn(Mode.AUTO);
        when(rules.missing(eq(1L),eq(2L),eq(4L),eq("TEST"),any())).thenReturn(
                new Policy(Missing.AUTO,null,null),new Policy(Missing.MINIMUM,null,1200L));
        var visit=new ParkingLedger.Visit(42,1,2,"TEST","PENDING_EXIT","TEMPORARY",null,null,null,4L,3L,null,"video",false);
        when(ledger.exitOnly(event,"TEST","TEMPORARY",null,null)).thenReturn(visit);
        desk.onDeviceEvent(event);
        verify(ledger).passage(event,"TEST",null,"MONTHLY","NO_CHARGE");
        desk.onDeviceEvent(event);
        verify(ledger).charge(visit,null,1200,0,1200,event.occurredAt());
        verify(ledger).passage(event,"TEST",42L,"TEMPORARY","PAYMENT_REQUIRED");
        verify(commands,never()).enqueueLaneOpen(any(),any(),any());
    }

    @Test
    void commissionedPlatformExitOpensOnlyForAutomaticFreePassage() {
        var images=mock(cn.iocoder.yudao.module.parking.image.ParkingImageService.class);
        var desk=new ParkingSessionService(ledger,access,rules,images,null,devices,commands,mapper,mock(ApplicationEventPublisher.class));
        var exit=new DeviceContext(3,1,2,4,"QY001","QY","","4.23","","EXIT",true,true,true,"S100");
        var event=new DeviceEvent(exit,"camera",EventType.PLATE_RECOGNITION,Instant.now(),false,
                mapper.createObjectNode().put("reportedDirection","in").put("plateNo","TEST"),false);
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(1,2,"TEST",event.occurredAt())).thenReturn("FREE");
        var visit=new ParkingLedger.Visit(42,1,2,"TEST","IN_PARK","FREE",null,5L,
                ParkingLedger.utc(event.occurredAt().minusSeconds(600)),null,null,null,"entry",false);
        when(ledger.active(1,2,"TEST")).thenReturn(Optional.of(visit));
        when(rules.resolve(1,2,4,"TEST","FREE")).thenReturn(Mode.MANUAL,Mode.DENY,Mode.AUTO);
        desk.onDeviceEvent(event);
        desk.onDeviceEvent(event);
        verify(commands,never()).enqueueLaneOpen(any(),any(),any());
        when(commands.enqueueLaneOpen(any(),eq("EXIT_FREE"),isNull())).thenReturn("open");
        desk.onDeviceEvent(event);
        verify(commands).enqueueLaneOpen(argThat(e -> !e.observationOnly()),eq("EXIT_FREE"),isNull());
        verify(ledger).pendingExit(eq(visit),any(),eq("FREE"),eq("open"));
    }

    @Test
    void manualExitPromptsOnlyWhenOpenWasQueued() {
        var publisher = mock(ApplicationEventPublisher.class);
        var desk = new ParkingSessionService(ledger,access,rules,null,null,devices,commands,mapper,publisher);
        var exit = new DeviceContext(3,1,2,4,"QY001","QY","","4.23","","EXIT",true,true,false,"FK");
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(devices.byId(3)).thenReturn(Optional.of(exit));
        when(commands.manualGateReady(exit)).thenReturn(true);
        when(devices.inbound(any(),anyString(),anyInt(),anyString(),anyString(),anyString())).thenReturn(true);
        when(ledger.vehicleType(eq(1L),eq(2L),eq("TEST"),any())).thenReturn("FREE");
        when(rules.resolve(1,2,4,"TEST","FREE")).thenReturn(Mode.AUTO);
        var visit = new ParkingLedger.Visit(42,1,2,"TEST","IN_PARK","FREE",null,5L,
                java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusHours(1),null,null,null,"entry",false);
        when(ledger.active(1,2,"TEST")).thenReturn(Optional.of(visit));
        when(commands.enqueueLaneOpen(any(),eq("MANUAL_EXIT_FREE"),eq(7L))).thenReturn(null,"cmd");
        try (var auth = mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            desk.manualPlate(2,4,3,"EXIT","TEST","AUTO","");
            verify(publisher,never()).publishEvent(isA(cn.iocoder.yudao.module.parking.device.service.CameraLedService.Prompt.class));
            desk.manualPlate(2,4,3,"EXIT","TEST","AUTO","");
            verify(publisher).publishEvent(argThat((Object value) ->
                    value instanceof cn.iocoder.yudao.module.parking.device.service.CameraLedService.Prompt p && "DESK_EXIT".equals(p.decision()) && "TEST".equals(p.plate())));
        }
    }

    @Test
    void paymentCannotBypassManualOrDeniedLane() {
        var visit = new ParkingLedger.Visit(1,1,2,"TEST","PENDING_EXIT","TEMPORARY",1L,5L,java.time.LocalDateTime.now(),4L,3L,null,"event",false);
        when(ledger.vehicleType(eq(1L),eq(2L),eq("TEST"),any())).thenReturn("TEMPORARY");
        when(rules.resolve(1,2,4,"TEST","TEMPORARY")).thenReturn(Mode.MANUAL,Mode.DENY);
        assertNull(service.afterPayment(visit));
        assertNull(service.afterPayment(visit));
        verify(rules).paymentDecision(1,2,3,"event",Mode.MANUAL);
        verify(rules).paymentDecision(1,2,3,"event",Mode.DENY);
        verifyNoInteractions(commands);
    }
}
