package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.parking.billing.BillingEngine;
import cn.iocoder.yudao.module.parking.billing.FeeRule;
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
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MissingEntryTest {
    final ParkingLedger ledger = mock(ParkingLedger.class);
    { when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,false,true,true,false,"TEMP")); }
    final LaneGateRules rules = mock(LaneGateRules.class);
    final DeviceStore devices = mock(DeviceStore.class);
    final DeviceCommandService commands = mock(DeviceCommandService.class);
    final ObjectMapper mapper = new ObjectMapper();
    final DeviceContext device = new DeviceContext(3,1,2,4,"test","SIMULATOR","test","1","","EXIT",true,true);
    final ParkingSessionService service = new ParkingSessionService(ledger,null,rules,null,new BillingEngine(),devices,commands,mapper,
            mock(ApplicationEventPublisher.class));
    final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    final DeviceEvent event = new DeviceEvent(device,"event",EventType.PLATE_RECOGNITION,now,false,
                mapper.createObjectNode().put("plateNo","TEST"));
    final ParkingLedger.Visit visit = new ParkingLedger.Visit(9,1,2,"TEST","PENDING_EXIT","TEMPORARY",null,null,null,4L,3L,null,"event",false);

    void setup(Policy policy) {
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(1,2,"TEST",now)).thenReturn("TEMPORARY");
        when(rules.resolve(1,2,4,"TEST","TEMPORARY")).thenReturn(Mode.AUTO);
        when(rules.missing(1,2,4,"TEST","TEMPORARY")).thenReturn(policy);
        when(ledger.exitOnly(eq(event),eq("TEST"),eq("TEMPORARY"),any(),any())).thenReturn(visit);
    }

    @Test void waitingExitChecksFeesBeforeAskingForApproval() {
        setup(new Policy(Missing.AUTO,null,null));
        when(rules.resolve(1,2,4,"TEST","TEMPORARY")).thenReturn(Mode.MANUAL);
        service.onDeviceEvent(event);
        verify(ledger).passage(event,"TEST",null,"TEMPORARY","MANUAL_REQUIRED");
        when(rules.missing(1,2,4,"TEST","TEMPORARY")).thenReturn(new Policy(Missing.MINIMUM,null,525L));
        service.onDeviceEvent(event);
        verify(ledger).passage(event,"TEST",9L,"TEMPORARY","PAYMENT_REQUIRED");
        verifyNoInteractions(commands);
    }

    @Test void militaryNoEntryStillHonorsExplicitDenial() {
        var military=new DeviceEvent(device,"mil",EventType.PLATE_RECOGNITION,now,false,
                mapper.createObjectNode().put("plateNo","湘A1234警"));
        when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,true,false,true,false,"TEMP"));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(1,2,"湘A1234警",now)).thenReturn("TEMPORARY");
        when(rules.resolve(1,2,4,"湘A1234警","TEMPORARY")).thenReturn(Mode.AUTO);
        when(rules.deniesMissing(1,2,4,"湘A1234警","TEMPORARY")).thenReturn(true,false);
        service.onDeviceEvent(military);
        verify(ledger).exception(military,"湘A1234警",null,"NO_ENTRY");
        verifyNoInteractions(commands);
        when(devices.byId(3)).thenReturn(Optional.of(device));
        when(commands.enqueue(any(),any(),any(),any(),any(),any(),any())).thenReturn("cmd");
        when(ledger.exitOnly(military,"湘A1234警","FREE",null,null)).thenReturn(visit);
        service.onDeviceEvent(military);
        verify(ledger).pendingExit(visit,military,"FREE","cmd");
    }

    @Test void minimumCharge() {
        setup(new Policy(Missing.MINIMUM,null,525L));
        service.onDeviceEvent(event);
        verify(ledger).charge(visit,null,525,0,525,now);
        verify(ledger).passage(event,"TEST",9L,"TEMPORARY","PAYMENT_REQUIRED");
        verifyNoInteractions(commands);
    }

    @Test void recentUsesLastConfirmedExit() {
        setup(new Policy(Missing.RECENT,600,null));
        Instant start = now.minusSeconds(7201);
        when(ledger.recentExit(1,2,"TEST",now,600)).thenReturn(Optional.of(start));
        when(ledger.vehicleRule(1,2,"TEST","TEMPORARY",now)).thenReturn(Optional.of(new FeeRule(5,0,false,500,200,3000,600)));
        service.onDeviceEvent(event);
        verify(ledger).exitOnly(event,"TEST","TEMPORARY",5L,start);
        verify(ledger).charge(visit,5L,900,0,900,now);
        verifyNoInteractions(commands);
    }

    @Test void missingHistoryAndDenyAreBlocked() {
        setup(new Policy(Missing.RECENT,600,null));
        service.onDeviceEvent(event);
        verify(ledger).exception(event,"TEST",null,"NO_RECENT_EXIT");
        setup(new Policy(Missing.DENY,null,null));
        service.onDeviceEvent(event);
        verify(ledger).exception(event,"TEST",null,"NO_ENTRY");
        verifyNoInteractions(commands);
    }

    @Test void autoCreatesExitWithoutEntry() {
        setup(new Policy(Missing.AUTO,null,null));
        when(devices.byId(3)).thenReturn(Optional.of(device));
        when(commands.enqueue(any(),any(),any(),any(),any(),any(),any())).thenReturn("cmd");
        service.onDeviceEvent(event);
        verify(ledger).pendingExit(visit,event,"TEMPORARY","cmd");
        verify(ledger,never()).begin(any(),any(),any(),any(),any(),anyBoolean());
    }

    @Test void validatesBoundsAndDirection() {
        assertThrows(ServiceException.class, () -> new Policy(Missing.RECENT,0,null).validate(true));
        assertThrows(ServiceException.class, () -> new Policy(Missing.MINIMUM,null,0L).validate(true));
        assertThrows(ServiceException.class, () -> new Policy(Missing.AUTO,null,null).validate(false));
    }

    @Test void exitOnlyOrderDoesNotCreateEntryOrOccupySpace() {
        var db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:exitOnly;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("""
                CREATE TABLE park_session(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,project_id BIGINT,
                  plate_no VARCHAR,status VARCHAR,vehicle_type VARCHAR,rule_version_id BIGINT,entry_lane_id BIGINT,
                  entry_at TIMESTAMP,exit_lane_id BIGINT,exit_device_id BIGINT,command_id VARCHAR,last_event_id VARCHAR,
                  billing_start_at TIMESTAMP,monthly_overflow BOOLEAN DEFAULT FALSE,active_plate VARCHAR DEFAULT 'TEST')
                """).update();
        db.sql("""
                CREATE TABLE park_order(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,project_id BIGINT,
                  session_id BIGINT UNIQUE,plate_no VARCHAR,rule_version_id BIGINT,status VARCHAR,original_cents BIGINT,
                  discount_cents BIGINT,due_cents BIGINT,calculated_at TIMESTAMP)
                """).update();
        var real = new ParkingLedger(db);
        db.sql("CREATE TABLE park_project(tenant_id INT,id INT,release_days INT)").update();
        db.sql("INSERT INTO park_project VALUES(1,2,90)").update();
        var saved = real.exitOnly(event,"TEST","TEMPORARY",null,null);
        assertNull(saved.entryLaneId());
        assertNull(saved.entryAt());
        assertEquals(0,real.reservedSpaces(1,2));
        real.charge(saved,null,525,0,525,now);
        real.charge(saved,null,525,0,525,now);
        assertEquals(525L,db.sql("SELECT due_cents FROM park_order").query(Long.class).single());
    }

    @Test void unmatchedReadsDoNotBlockBackfill() {
        var db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:backfill;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_pass_record(id bigint,tenant_id bigint,project_id bigint,plate_no varchar,decision varchar,direction varchar,session_id bigint,event_type varchar,occurred_at timestamp)").update();
        var ledger=new ParkingLedger(db);
        var at=Instant.now();
        db.sql("INSERT INTO park_pass_record VALUES (1,1,2,'TEST','RECOGNIZED_ONLY','EXIT',NULL,'READ',?),(2,1,2,'TEST','NO_CHARGE','EXIT',NULL,'READ',?)")
                .params(ParkingLedger.utc(at.plusSeconds(60)),ParkingLedger.utc(at.plusSeconds(120))).update();
        assertTrue(!ledger.conflictsWithEntry(1,2,"TEST",at));
        db.sql("UPDATE park_pass_record SET session_id=3 WHERE id=2").update();
        assertTrue(ledger.conflictsWithEntry(1,2,"TEST",at));
        assertTrue(!ledger.conflictsWithEntry(1,2,"TEST",at.plusSeconds(180)));
    }

    @Test void historyScopeAndBoundary() {
        var db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:recent;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_pass_record(tenant_id BIGINT,project_id BIGINT,plate_no VARCHAR,decision VARCHAR,direction VARCHAR,historical INT,occurred_at TIMESTAMP)").update();
        var real = new ParkingLedger(db);
        Instant at = now.minusSeconds(90 * 60L);
        db.sql("INSERT INTO park_pass_record VALUES (1,2,'TEST','VEHICLE_EXITED','EXIT',0,?)").param(ParkingLedger.utc(at)).update();
        db.sql("INSERT INTO park_pass_record VALUES (1,2,'TEST','VEHICLE_EXITED','EXIT',1,?),(1,2,'TEST','PENDING_EXIT','EXIT',0,?),(1,3,'TEST','VEHICLE_EXITED','EXIT',0,?)")
                .params(ParkingLedger.utc(now.minusSeconds(1)),ParkingLedger.utc(now.minusSeconds(2)),ParkingLedger.utc(now.minusSeconds(3))).update();
        assertEquals(at,real.recentExit(1,2,"TEST",now,90).orElseThrow());
        assertTrue(real.recentExit(1,2,"TEST",now.plusMillis(1),90).isEmpty());
    }
}
