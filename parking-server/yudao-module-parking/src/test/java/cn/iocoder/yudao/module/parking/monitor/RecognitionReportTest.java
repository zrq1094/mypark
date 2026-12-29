package cn.iocoder.yudao.module.parking.monitor;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Instant;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecognitionReportTest {
    @Test void bindingIsScopedToBrowserAndActiveVisit() {
        var db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:scan;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("""
                CREATE TABLE park_recognition(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,
                device_id bigint,lane_id bigint,event_id varchar,direction varchar,brand varchar,plate_no varchar,
                recognition_status varchar,historical boolean,occurred_at timestamp,received_at timestamp,
                scan_bound_at timestamp,scan_serial varchar,scan_token varchar,scan_owner varchar,scan_decision varchar,issued_plate varchar,
                unique(device_id,event_id))
                """).update();
        db.sql("CREATE TABLE park_session(tenant_id bigint,project_id bigint,plate_no varchar,active_plate varchar)").update();
        for (String table:java.util.List.of("park_vehicle","park_month_access"))
            db.sql("CREATE TABLE "+table+"(tenant_id bigint,project_id bigint,plate_no varchar)").update();
        var ledger=new cn.iocoder.yudao.module.parking.session.dal.ParkingLedger(db);
        var device=new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true,true,"S100");
        var store=new DeviceStore(db);
        var at=Instant.now();
        store.recognition(device,"a",null,"NO_PLATE",false,at);
        var event=new cn.iocoder.yudao.module.parkingdevice.core.model.DeviceEvent(device,"a",
                cn.iocoder.yudao.module.parkingdevice.core.model.EventType.PLATE_RECOGNITION,at,false,null,true);
        assertTrue(ledger.offerScan(event,"token"));
        var scan=ledger.scan("token",true).orElseThrow();
        assertTrue(ledger.latestScan(scan));
        String plate="A7K3M9P2无";
        assertFalse(ledger.plateUsed(scan,plate));
        db.sql("""
                CREATE TABLE park_pass_record(tenant_id bigint,project_id bigint,device_id bigint,lane_id bigint,
                direction varchar,event_id varchar,plate_no varchar,image_id bigint,plate_image_id bigint,
                oss_full_path varchar,oss_plate_path varchar)
                """).update();
        db.sql("INSERT INTO park_pass_record VALUES(1,2,3,4,'ENTRY','a',NULL,42,NULL,'full.jpg',NULL)").update();
        db.sql("INSERT INTO park_pass_record VALUES(1,2,3,4,'ENTRY','scan-1',?,NULL,54,NULL,NULL)").param(plate).update();
        db.sql("CREATE TABLE park_project(tenant_id bigint,id bigint,timezone varchar)").update();
        db.sql("CREATE TABLE park_lane(tenant_id bigint,project_id bigint,id bigint,name varchar)").update();
        db.sql("INSERT INTO park_project VALUES(1,2,'Asia/Shanghai')").update();
        db.sql("INSERT INTO park_lane VALUES(1,2,4,'东门入口'),(1,3,4,'其他项目')").update();
        ledger.finishScan(scan,"owner",plate,"PENDING_ENTRY");
        var details=ledger.entryDetails(scan).orElseThrow();
        assertEquals("东门入口",details.laneName());
        assertNotNull(details.scanBoundAt());
        assertEquals(1,db.sql("""
                SELECT COUNT(*) FROM park_pass_record WHERE event_id='scan-1' AND image_id=42
                AND plate_image_id=54 AND oss_full_path='full.jpg' AND oss_plate_path IS NULL
                """).query(Integer.class).single());
        assertTrue(ledger.plateUsed(scan,plate));
        assertEquals(plate,ledger.scan("token",false).orElseThrow().plateNo());
        db.sql("INSERT INTO park_session VALUES(1,2,?,?)").params(plate,plate).update();
        assertEquals(java.util.List.of(plate),ledger.boundVehicles(scan,"owner"));
        assertTrue(ledger.boundVehicles(scan,"other").isEmpty());
        db.sql("UPDATE park_session SET active_plate=NULL").update();
        assertTrue(ledger.boundVehicles(scan,"owner").isEmpty());
        store.recognition(device,"b","TEST88","RECOGNIZED",false,at);
        assertFalse(ledger.latestScan(scan));
    }

    @Test void archiveAndFilter() {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:recReport;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("""
                CREATE TABLE park_recognition(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,
                device_id bigint,lane_id bigint,event_id varchar,direction varchar,brand varchar,plate_no varchar,
                recognition_status varchar,historical boolean,occurred_at timestamp,received_at timestamp,
                unique(device_id,event_id))
                """).update();
        db.sql("CREATE TABLE park_device(id bigint,tenant_id bigint,project_id bigint,code varchar,name varchar)").update();
        db.sql("CREATE TABLE park_lane(id bigint,tenant_id bigint,project_id bigint,name varchar)").update();
        db.sql("CREATE TABLE park_pass_record(device_id bigint,tenant_id bigint,project_id bigint,event_id varchar,image_id bigint,plate_image_id bigint,vehicle_type varchar,decision varchar,id bigint,oss_full_path varchar,oss_plate_path varchar)").update();
        db.sql("INSERT INTO park_device VALUES (3,1,2,'HX001','north')").update();
        db.sql("INSERT INTO park_pass_record VALUES (3,1,2,'a',7,8,'TEMPORARY','PENDING_ENTRY',99,'a.jpg',null)").update();
        db.sql("CREATE TABLE park_device_command(id bigint,device_id bigint,tenant_id bigint,project_id bigint,event_id varchar,command_type varchar,simulated int,status varchar)").update();
        db.sql("INSERT INTO park_device_command VALUES(1,3,1,2,'a','HX_OPEN',0,'EXECUTED')").update();
        var store = new DeviceStore(db);
        var device = new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true);
        var at = Instant.parse("2026-12-21T08:00:00Z");
        for (int i=0;i<2;i++) store.recognition(device,"a","TEST88","RECOGNIZED",false,at.plusMillis(999));
        store.recognition(device,"b",null,"NO_PLATE",true,at.plusSeconds(1));
        store.recognition(new DeviceContext(9,8,2,4,"other","HX","","1.21","","ENTRY",true,true),
                "a","OTHER","RECOGNIZED",false,at);
        var grants = mock(ProjectAccess.class);
        when(grants.current()).thenReturn(new ProjectAccess.Scope(1,false,Set.of(2L)));
        var service = new ParkingReadService(db,grants);
        var page = new PageParam();
        var all = service.recognition(2,page,null,null,null,null,null);
        assertEquals(2L,all.getTotal());
        assertEquals("NO_PLATE",all.getList().getFirst().get("recognitionStatus"));
        var found = service.recognition(2,page,"88","HX0","ENTRY",at.toEpochMilli(),at.toEpochMilli());
        assertEquals(1L,found.getTotal());
        assertEquals("TEMPORARY",found.getList().getFirst().get("vehicleType"));
        assertEquals("EXECUTED",found.getList().getFirst().get("gateStatus"));
        assertEquals(99L,found.getList().getFirst().get("ossFullId"));
        assertEquals(7L,found.getList().getFirst().get("imageId"));
        assertEquals(0L,service.recognition(2,page,null,"north","EXIT",null,null).getTotal());
        assertThrows(RuntimeException.class,()->service.recognition(5,page,null,null,null,null,null));
    }
}
