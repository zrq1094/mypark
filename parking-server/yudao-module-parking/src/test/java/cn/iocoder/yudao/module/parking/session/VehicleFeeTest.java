package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.module.parking.billing.BillingEngine;
import cn.iocoder.yudao.module.parking.billing.FeeRule;
import cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService.Settings;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.utc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VehicleFeeTest {
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @Test void expiryDuringStay() { verifyCharge(10800,1800,500); }
    @Test void alreadyExpiredOnEntry() { verifyCharge(5400,10800,700); }

    private void verifyCharge(int parkedSeconds, int expiredSeconds, long cents) {
        var ledger = mock(ParkingLedger.class);
        when(ledger.settings(1,2)).thenReturn(new Settings(90,"湘",true,0,5,3,false,24,false,false,true,true,false,"TEMP"));
        var rules = mock(LaneGateRules.class);
        var mapper = new ObjectMapper();
        var service = new ParkingSessionService(ledger,null,rules,null,new BillingEngine(),null,null,mapper,
                mock(ApplicationEventPublisher.class));
        var device = new DeviceContext(3,1,2,4,"test","SIMULATOR","test","1","","EXIT",true,true);
        var event = new DeviceEvent(device,"event",EventType.PLATE_RECOGNITION,now,false,
                mapper.createObjectNode().put("plateNo","TEST"));
        var visit = new ParkingLedger.Visit(9,1,2,"TEST","IN_PARK","MONTHLY",7L,5L,
                utc(now.minusSeconds(parkedSeconds)),null,null,null,"entry",false);
        var rate = new FeeRule(7,0,false,500,200,3000,600);
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.active(1,2,"TEST")).thenReturn(Optional.of(visit));
        when(ledger.vehicleType(1,2,"TEST",now)).thenReturn("TEMPORARY");
        when(rules.resolve(1,2,4,"TEST","TEMPORARY")).thenReturn(LaneGateRules.Mode.AUTO);
        when(ledger.lastExpiry(1,2,"TEST",now)).thenReturn(Optional.of(now.minusSeconds(expiredSeconds)));
        when(ledger.rule(1,2,7)).thenReturn(Optional.of(rate));
        service.onDeviceEvent(event);
        verify(ledger).due(visit,rate,cents,0,cents,now);
    }

    @Test void typeOverridesAndVersionSelection() {
        var db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:feeBindings;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_vehicle_type_fee(tenant_id BIGINT,project_id BIGINT,vehicle_type_id BIGINT,rule_id BIGINT)").update();
        db.sql("CREATE TABLE park_vehicle_type(id BIGINT,tenant_id BIGINT,category VARCHAR,deleted INT)").update();
        db.sql("CREATE TABLE park_vehicle(tenant_id BIGINT,project_id BIGINT,plate_no VARCHAR,vehicle_type_id BIGINT,enabled INT)").update();
        db.sql("CREATE TABLE park_month_access(id BIGINT,tenant_id BIGINT,project_id BIGINT,plate_no VARCHAR,starts_at TIMESTAMP,ends_at TIMESTAMP,enabled INT,vehicle_type_id BIGINT)").update();
        db.sql("CREATE TABLE park_fee_rule(id BIGINT,tenant_id BIGINT,project_id BIGINT,enabled INT)").update();
        db.sql("""
                CREATE TABLE park_fee_rule_version(id BIGINT,tenant_id BIGINT,project_id BIGINT,rule_id BIGINT,
                effective_at TIMESTAMP,free_seconds BIGINT,deduct_free BOOLEAN,first_hour_cents BIGINT,
                later_hour_cents BIGINT,max_cents BIGINT,grace_seconds BIGINT,billing_mode VARCHAR,rate_json VARCHAR,billing_zone VARCHAR)
                """).update();
        db.sql("INSERT INTO park_vehicle_type VALUES(4,1,'MONTHLY',0),(5,1,'MONTHLY',0),(6,1,'TEMPORARY',0)").update();
        db.sql("INSERT INTO park_vehicle_type_fee VALUES(1,2,4,11),(1,2,5,12)").update();
        db.sql("INSERT INTO park_fee_rule VALUES(11,1,2,1),(12,1,2,1),(13,1,2,1)").update();
        for(int i=11;i<=13;i++) db.sql("INSERT INTO park_fee_rule_version VALUES(?,1,2,?,?,0,FALSE,500,200,3000,600,'LEGACY',NULL,'Asia/Shanghai')")
                .params(i,i,utc(now.minusSeconds(100-i))).update();
        db.sql("INSERT INTO park_vehicle VALUES(1,2,'CUSTOM',5,1)").update();
        db.sql("INSERT INTO park_month_access VALUES(1,1,2,'EXPIRED','2020-01-01',?,1,NULL)").param(utc(now.minusSeconds(60))).update();
        var ledger = new ParkingLedger(db);
        assertEquals(11,ledger.vehicleRule(1,2,"EXPIRED","TEMPORARY",now).orElseThrow().version());
        db.sql("UPDATE park_month_access SET vehicle_type_id=5").update();
        assertEquals(12,ledger.vehicleRule(1,2,"EXPIRED","TEMPORARY",now).orElseThrow().version());
        assertEquals(12,ledger.vehicleRule(1,2,"CUSTOM","MONTHLY",now).orElseThrow().version());
        assertEquals(13,ledger.vehicleRule(1,2,"OTHER","TEMPORARY",now).orElseThrow().version());
        assertEquals(13,ledger.overflowRule(1,2,now).orElseThrow().version());
        db.sql("INSERT INTO park_vehicle_type_fee VALUES(1,2,6,11)").update();
        assertEquals(11,ledger.overflowRule(1,2,now).orElseThrow().version());
        assertTrue(ledger.vehicleRule(2,2,"EXPIRED","TEMPORARY",now).isEmpty());
    }
}
