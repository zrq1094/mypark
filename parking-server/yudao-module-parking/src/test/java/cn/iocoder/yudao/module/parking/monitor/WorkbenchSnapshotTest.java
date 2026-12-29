package cn.iocoder.yudao.module.parking.monitor;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.dal.dataobject.ProjectDO;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import cn.iocoder.yudao.module.parking.monitor.dal.OperationsRepository;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.Set;
import java.util.List;
import cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService;
import cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkbenchSnapshotTest {
    @Test void remainingSpacesWithoutLanes() {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:deskSpaces;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_project(id int,tenant_id int,deleted int,release_days int,province varchar,cancel_allowed boolean,money_digits int,other_seconds int,same_seconds int,recent_enabled boolean,recent_hours int,debt_notice boolean,military_auto boolean,zero_auto boolean,temporary_reentry boolean,full_auto boolean,overflow_mode varchar)").update();
        db.sql("INSERT INTO park_project VALUES(2,1,0,90,'湘',true,0,5,3,false,24,false,false,true,true,false,'TEMP')").update();
        db.sql("CREATE TABLE park_session(tenant_id bigint,project_id bigint,active_plate varchar,entry_at timestamp)").update();
        db.sql("INSERT INTO park_session VALUES(1,2,'A',now()),(1,2,'B',null),(1,2,null,now()),(1,3,'C',now()),(2,2,'D',now())").update();
        var access = mock(ProjectAccess.class);
        var scope = new ProjectAccess.Scope(1,false,Set.of(2L));
        when(access.current()).thenReturn(scope);
        var catalog = mock(CatalogService.class);
        var project = new ProjectDO();
        project.setCapacity(10L);
        when(catalog.scopedProject(2,scope)).thenReturn(project);
        var repository = mock(OperationsRepository.class);
        var service = new OperationsService(access,catalog,repository,new ParkingLedger(db),null);
        var result = service.snapshot(2,false);
        assertEquals(10,result.capacity());
        assertEquals(9,result.remainingSpaces());
        assertTrue(result.lanes().isEmpty());
        verify(repository).workbench(1,2,false);
        assertEquals("湘",result.settings().province());
        db.sql("UPDATE park_session SET entry_at=DATEADD('DAY',-91,CURRENT_TIMESTAMP) WHERE entry_at IS NOT NULL").update();
        assertEquals(10,service.snapshot(2,false).remainingSpaces());
        db.sql("UPDATE park_project SET release_days=0").update();
        assertEquals(9,service.snapshot(2,false).remainingSpaces());
        var settings=new ProjectSettingsService(access,catalog,db);
        db.sql("ALTER TABLE park_project ADD inner_rule_id BIGINT").update();
        db.sql("ALTER TABLE park_project ADD inner_collect_here INT DEFAULT 0").update();
        db.sql("CREATE TABLE park_fee_rule(id bigint,tenant_id bigint,project_id bigint,name varchar,enabled int)").update();
        db.sql("CREATE TABLE park_fee_rule_version(tenant_id bigint,project_id bigint,rule_id bigint,effective_at timestamp)").update();
        db.sql("INSERT INTO park_fee_rule VALUES(10,1,2,'inner',1),(11,1,3,'other',1),(12,1,2,'disabled',0)").update();
        db.sql("INSERT INTO park_fee_rule_version VALUES(1,2,10,'2020-01-01'),(1,3,11,'2020-01-01'),(1,2,12,'2020-01-01')").update();
        assertNull(settings.inner(2).ruleId());
        assertEquals(1,settings.inner(2).rules().size());
        assertThrows(RuntimeException.class,()->settings.save(new Change(2,"innerRuleId","11",false)));
        assertThrows(RuntimeException.class,()->settings.save(new Change(2,"innerRuleId","12",true)));
        settings.save(new Change(2,"innerRuleId","10",true));
        assertTrue(settings.inner(2).collectHere());
        assertEquals(10L,settings.inner(2).ruleId());
        settings.save(new Change(2,"innerRuleId","0",false));
        assertNull(settings.inner(2).ruleId());
        settings.save(new Change(2,"province","粤"));
        assertEquals("粤",settings.get(2).province());
        assertEquals(3,settings.get(2).sameSeconds());
        for (String field : List.of("militaryAuto","zeroAuto","temporaryReentry","fullAuto"))
            settings.save(new Change(2,field,Boolean.toString(field.equals("militaryAuto") || field.equals("fullAuto"))));
        var gates=service.snapshot(2,false).settings();
        assertTrue(gates.militaryAuto() && gates.fullAuto());
        assertFalse(gates.zeroAuto() || gates.temporaryReentry());
        assertThrows(RuntimeException.class,()->settings.save(new Change(2,"moneyDigits","3")));
        assertThrows(RuntimeException.class,()->settings.save(new Change(2,"capacity","900")));
        var lookup=new Lookup(2,List.of("TEST"));
        assertTrue(settings.debts(lookup).isEmpty());
        settings.save(new Change(2,"debtNotice","true"));
        db.sql("CREATE TABLE park_order(tenant_id int,project_id int,plate_no varchar,status varchar,due_cents bigint)").update();
        db.sql("INSERT INTO park_order VALUES(1,2,'TEST','UNPAID',123),(2,2,'TEST','UNPAID',20),(1,3,'TEST','UNPAID',300)").update();
        assertEquals(List.of(new Debt("TEST",123)),settings.debts(lookup));
        db.sql("CREATE TABLE park_pass_record(tenant_id int,project_id int,plate_no varchar,historical int,event_type varchar,decision varchar,occurred_at timestamp,lane_id int)").update();
        var now=java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var device=new cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext(3,1,2,4,"test","SIMULATOR","test","1","","EXIT",true,true);
        var event=new cn.iocoder.yudao.module.parkingdevice.core.model.DeviceEvent(device,"evt",
                cn.iocoder.yudao.module.parkingdevice.core.model.EventType.PLATE_RECOGNITION,now,false,
                new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("plateNo","TEST"));
        db.sql("INSERT INTO park_pass_record VALUES(1,2,'TEST',0,'PLATE_RECOGNITION','PAYMENT_REQUIRED',?,4)")
                .param(java.time.LocalDateTime.ofInstant(now.minusSeconds(3),java.time.ZoneOffset.UTC)).update();
        var ledger=new ParkingLedger(db);
        assertFalse(ledger.repeated(event,"TEST"));
        db.sql("UPDATE park_pass_record SET lane_id=5").update();
        assertTrue(ledger.repeated(event,"TEST"));
        assertFalse(ledger.repeated(event,"OTHER"));
        settings.save(new Change(2,"otherSeconds","0"));
        assertFalse(ledger.repeated(event,"TEST"));
        project.setCapacity(0L);
        assertEquals(0,service.snapshot(2,false).remainingSpaces());
    }
}
