package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.module.parking.billing.BillingEngine;
import cn.iocoder.yudao.module.parking.billing.FeeRule;
import cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService.Settings;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules;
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
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.utc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MonthlyQuotaTest {
    final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    final ObjectMapper mapper = new ObjectMapper();
    final FeeRule rate = new FeeRule(8,0,false,500,200,3000,600);
    final ParkingLedger ledger = mock(ParkingLedger.class);
    { when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,false,true,true,false,"TEMP")); }
    final LaneGateRules rules = mock(LaneGateRules.class);
    final DeviceStore devices = mock(DeviceStore.class);
    final DeviceCommandService commands = mock(DeviceCommandService.class);
    final ParkingSessionService service = new ParkingSessionService(ledger,null,rules,null,new BillingEngine(),
            devices,commands,mapper,mock(ApplicationEventPublisher.class));

    DeviceEvent event(String direction) {
        var device = new DeviceContext(3,1,2,4,"test","SIMULATOR","test","1","",direction,true,true);
        return new DeviceEvent(device,"event",EventType.PLATE_RECOGNITION,now,false,
                mapper.createObjectNode().put("plateNo","BB"));
    }

    private final DriverManagerDataSource source = new DriverManagerDataSource(
            "jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
    private final JdbcClient db = JdbcClient.create(source);

    private ParkingLedger setup() {
        db.sql("CREATE TABLE park_project(id BIGINT,tenant_id BIGINT,capacity INT,enabled INT,deleted INT)").update();
        db.sql("INSERT INTO park_project VALUES(2,1,30,1,0)").update();
        db.sql("""
                CREATE TABLE park_month_card(id BIGINT,tenant_id BIGINT,project_id BIGINT,space_count INT,
                  starts_at TIMESTAMP,ends_at TIMESTAMP,deleted INT,enabled INT)
                """).update();
        db.sql("INSERT INTO park_month_card VALUES(1,1,2,1,'2020-01-01','2099-01-01',0,1)").update();
        db.sql("CREATE TABLE park_month_plate(tenant_id BIGINT,project_id BIGINT,card_id BIGINT,plate_no VARCHAR)").update();
        db.sql("INSERT INTO park_month_plate VALUES(1,2,1,'AA'),(1,2,1,'BB'),(1,2,1,'CC')").update();
        db.sql("""
                CREATE TABLE park_session(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,project_id BIGINT,
                  plate_no VARCHAR,status VARCHAR,vehicle_type VARCHAR,rule_version_id BIGINT,entry_lane_id BIGINT,
                  entry_at TIMESTAMP,exit_lane_id BIGINT,exit_device_id BIGINT,exit_at TIMESTAMP,command_id VARCHAR,
                  last_event_id VARCHAR,monthly_overflow INT,smart_card_id BIGINT,promoted_at TIMESTAMP,active_plate VARCHAR AS
                    (CASE WHEN status IN ('PENDING_ENTRY','IN_PARK','PENDING_EXIT') THEN plate_no END))
                """).update();
        db.sql("ALTER TABLE park_project ADD release_days INT DEFAULT 90").update();
        return new ParkingLedger(db);
    }

    @Test void twoEntrancesShareOneReservation() throws Exception {
        var store = setup();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var ready = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var attempts = java.util.List.of("AA","BB").stream().map(plate -> executor.submit(() -> {
                ready.await(5,TimeUnit.SECONDS);
                return tx.execute(status -> {
                    store.lockProject(1,2).orElseThrow();
                    boolean full = store.monthlyFull(1,2,plate,now);
                    store.begin(event("ENTRY"),plate,full ? "TEMPORARY" : "MONTHLY",8L,plate,full);
                    return full;
                });
            })).toList();
            assertNotEquals(attempts.get(0).get(5,TimeUnit.SECONDS),attempts.get(1).get(5,TimeUnit.SECONDS));
            assertEquals(1,db.sql("SELECT COUNT(*) FROM park_session WHERE vehicle_type='MONTHLY'").query(Integer.class).single());
        }
    }

    @Test void sharedCapacityAndRelease() {
        var store = setup();
        var entry = event("ENTRY");
        assertFalse(store.monthlyFull(1,2,"BB",now));
        long first = store.begin(entry,"AA","MONTHLY",7L,"cmd",false);
        assertTrue(store.monthlyFull(1,2,"BB",now));
        var visit = store.visit(1,2,first).orElseThrow();
        store.confirm(visit,true,now);
        assertTrue(store.monthlyFull(1,2,"BB",now));
        store.begin(entry,"BB","TEMPORARY",8L,"other",true);
        assertTrue(store.active(1,2,"BB").orElseThrow().monthlyOverflow());
        store.pendingExit(visit,event("EXIT"),"MONTHLY","exit");
        assertTrue(store.monthlyFull(1,2,"CC",now));
        store.confirm(visit,false,now);
        assertFalse(store.monthlyFull(1,2,"CC",now));
        db.sql("UPDATE park_month_card SET space_count=2").update();
        store.begin(entry,"AA","MONTHLY",7L,"new",false);
        assertFalse(store.monthlyFull(1,2,"CC",now));
        store.begin(entry,"CC","MONTHLY",7L,"third",false);
        assertTrue(store.monthlyFull(1,2,"BB",now));
        db.sql("UPDATE park_session SET status='CANCELLED' WHERE plate_no='CC'").update();
        assertFalse(store.monthlyFull(1,2,"BB",now));
    }

    @Test void denyFullCardBeforeGate() {
        when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,false,true,true,true,"DENY"));
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(1,2,"BB",now)).thenReturn("MONTHLY");
        when(ledger.monthlyFull(1,2,"BB",now)).thenReturn(true);
        var e=event("ENTRY");
        service.onDeviceEvent(e);
        verify(ledger).exception(e,"BB",null,"PARK_FULL");
        verifyNoInteractions(commands);
    }

    @Test void twoSpacesPromoteInOrderAndReserveAgain() {
        var store=setup();
        db.sql("UPDATE park_month_card SET space_count=2").update();
        db.sql("INSERT INTO park_month_plate VALUES(1,2,1,'DD')").update();
        var e=event("ENTRY");
        for (String plate:java.util.List.of("AA","BB","CC","DD")) {
            boolean full=store.monthlyFull(1,2,plate,now);
            long id=store.begin(e,plate,full?"TEMPORARY":"MONTHLY",8L,plate,full);
            if (full) store.queueSmart(1,2,plate,now,id);
            store.confirm(store.visit(1,2,id).orElseThrow(),true,now);
        }
        var c=store.active(1,2,"CC").orElseThrow();
        var d=store.active(1,2,"DD").orElseThrow();
        store.promoteWaiting(1,2,now);
        assertTrue(store.promotedAt(c).isEmpty());
        store.confirm(store.active(1,2,"AA").orElseThrow(),false,now.plusSeconds(60));
        store.promoteWaiting(1,2,now.plusSeconds(60));
        assertEquals(now.plusSeconds(60),store.promotedAt(c).orElseThrow());
        assertTrue(store.promotedAt(d).isEmpty());
        assertTrue(store.monthlyFull(1,2,"AA",now.plusSeconds(61)));
        store.confirm(c,false,now.plusSeconds(90));
        store.promoteWaiting(1,2,now.plusSeconds(90));
        assertEquals(now.plusSeconds(90),store.promotedAt(d).orElseThrow());
    }

    @Test void smartChargesOnlyBeforePromotion() {
        var stay = new ParkingLedger.Visit(9,1,2,"BB","IN_PARK","TEMPORARY",8L,5L,
                utc(now.minusSeconds(5400)),4L,3L,null,"event",true);
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.active(1,2,"BB")).thenReturn(Optional.of(stay));
        when(ledger.vehicleType(1,2,"BB",now)).thenReturn("MONTHLY");
        when(ledger.rule(1,2,8)).thenReturn(Optional.of(rate));
        when(ledger.promotedAt(stay)).thenReturn(Optional.of(now.minusSeconds(3600)));
        when(rules.resolve(1,2,4,null,"TEMPORARY")).thenReturn(LaneGateRules.Mode.MANUAL);
        service.onDeviceEvent(event("EXIT"));
        verify(ledger).due(stay,rate,500,0,500,now);
    }

    @Test void overflowUsesTemporaryRuleBeforeOpening() {
        var entry = event("ENTRY");
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(1,2,"BB",now)).thenReturn("MONTHLY");
        when(ledger.monthlyFull(1,2,"BB",now)).thenReturn(true);
        when(rules.resolve(1,2,4,null,"TEMPORARY")).thenReturn(LaneGateRules.Mode.AUTO);
        service.onDeviceEvent(entry);
        verify(ledger).exception(entry,"BB",null,"NO_FEE_RULE");
        verifyNoInteractions(commands);
        when(ledger.overflowRule(1,2,now)).thenReturn(Optional.of(rate));
        when(devices.byId(3)).thenReturn(Optional.of(entry.device()));
        when(commands.enqueue(any(),any(),any(),any(),any(),any(),any())).thenReturn("cmd");
        service.onDeviceEvent(entry);
        verify(ledger).begin(entry,"BB","TEMPORARY",8L,"cmd",true);
    }

    @Test void overflowStaysTemporaryThroughExitAndPayment() {
        var exit = event("EXIT");
        var stay = new ParkingLedger.Visit(9,1,2,"BB","IN_PARK","TEMPORARY",8L,5L,
                utc(now.minusSeconds(5400)),4L,3L,null,"event",true);
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.active(1,2,"BB")).thenReturn(Optional.of(stay));
        when(ledger.vehicleType(eq(1L),eq(2L),eq("BB"),any())).thenReturn("MONTHLY");
        when(ledger.rule(1,2,8)).thenReturn(Optional.of(rate));
        when(rules.resolve(1,2,4,null,"TEMPORARY")).thenReturn(LaneGateRules.Mode.MANUAL);
        service.onDeviceEvent(exit);
        verify(ledger).due(stay,rate,700,0,700,now);
        verify(ledger).pendingExit(stay,exit,"TEMPORARY",null);
        verify(ledger,never()).lastExpiry(anyLong(),anyLong(),any(),any());
        assertNull(service.afterPayment(stay));
        verify(rules).paymentDecision(1,2,3,"event",LaneGateRules.Mode.MANUAL);
        verifyNoInteractions(commands);
    }
}
