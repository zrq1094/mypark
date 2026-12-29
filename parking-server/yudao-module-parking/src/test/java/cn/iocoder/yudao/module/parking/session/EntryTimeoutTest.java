package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.EntryTimeoutService;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

public class EntryTimeoutTest {
    public static java.sql.Timestamp utc(int precision) { return java.sql.Timestamp.valueOf("2026-12-26 10:00:00"); }

    @Test void deadlineControlsRecordingAndNeverDuplicates() {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:entryTimer;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db=JdbcClient.create(ds);
        db.sql("CREATE ALIAS UTC_TIMESTAMP FOR 'cn.iocoder.yudao.module.parking.session.EntryTimeoutTest.utc'").update();
        db.sql("CREATE TABLE park_lane(id bigint,tenant_id bigint,project_id bigint,direction varchar,enabled int,deleted int)").update();
        db.sql("CREATE TABLE park_device(id bigint,lane_id bigint,tenant_id bigint,project_id bigint,position varchar,enabled int,deleted int)").update();
        db.sql("CREATE TABLE park_pass_record(id bigint,tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,plate_no varchar,event_id varchar,entry_deadline timestamp,record_timeout_entry boolean,popup_timeout_at timestamp,decision varchar,historical int,direction varchar,session_id bigint,vehicle_type varchar)").update();
        db.sql("CREATE TABLE park_session(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,plate_no varchar,status varchar,vehicle_type varchar,rule_version_id bigint,entry_lane_id bigint,entry_at timestamp,last_event_id varchar,monthly_overflow boolean)").update();
        for (int i=1;i<=4;i++) {
            db.sql("INSERT INTO park_lane VALUES(?,1,2,'ENTRY',1,0)").param(i).update();
            db.sql("INSERT INTO park_device VALUES(?,?,1,2,'PRIMARY',1,0)").params(i,i).update();
            db.sql("INSERT INTO park_pass_record VALUES(?,1,2,?,?,?,?,?,?,NULL,'MANUAL_REQUIRED',0,'ENTRY',NULL,'FREE')")
                    .params(i,i,i,"A"+i,"e"+i,i==3?"2026-12-26 10:00:01":"2026-12-26 09:59:59",i!=2).update();
        }
        db.sql("UPDATE park_pass_record SET lane_id=4 WHERE id=3").update();
        db.sql("UPDATE park_pass_record SET id=5 WHERE id=3").update();
        var ledger=mock(ParkingLedger.class);
        when(ledger.lockProject(1,2)).thenReturn(Optional.of(10));
        when(ledger.vehicleType(eq(1L),eq(2L),anyString(),any())).thenReturn("FREE");
        var rules=mock(LaneGateRules.class);
        when(rules.resolve(eq(1L),eq(2L),anyLong(),anyString(),anyString())).thenReturn(LaneGateRules.Mode.MANUAL);
        var job=new EntryTimeoutService(db,ledger,rules,new TransactionTemplate(new DataSourceTransactionManager(ds)),mock(ApplicationEventPublisher.class));
        job.expire();
        job.expire();
        assertEquals(3,db.sql("SELECT COUNT(*) FROM park_pass_record WHERE popup_timeout_at IS NOT NULL").query(Integer.class).single());
        assertEquals("A1",db.sql("SELECT plate_no FROM park_session").query(String.class).single());
        assertEquals(1,db.sql("SELECT COUNT(*) FROM park_session s JOIN park_pass_record p ON p.session_id=s.id AND p.entry_deadline=s.entry_at WHERE s.status='IN_PARK' AND p.decision='VEHICLE_ENTERED'").query(Integer.class).single());
    }
}
