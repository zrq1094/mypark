package cn.iocoder.yudao.module.parking.monitor;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RealtimePassageTest {
    @Test void linksByVisitAndPreservesUnmatchedEvents() throws Exception {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:livePass;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        // H2 fixture encodes the operator ID followed by the remark.
        db.sql("CREATE ALIAS JSON_EXTRACT AS 'String extract(String json, String path) { if(json==null)return null; return path.endsWith(\"operatorId\") ? json.substring(0,1) : path.endsWith(\"remark\") ? json.substring(1) : null; }'").update();
        db.sql("CREATE ALIAS JSON_UNQUOTE AS 'String unquote(String value) { return value; }'").update();
        db.sql("""
                CREATE TABLE park_pass_record(id bigint, inner_area_id bigint, tenant_id bigint, project_id bigint, device_id bigint,
                  lane_id bigint, plate_no varchar, vehicle_type varchar, direction varchar, decision varchar,
                  historical boolean, occurred_at timestamp, image_id bigint, plate_image_id bigint,
                  event_type varchar, event_id varchar, session_id bigint,oss_full_path varchar,oss_plate_path varchar,manual_area_id bigint,manual_operator_id bigint,manual_remark varchar,popup_timeout_at timestamp)
                """).update();
        db.sql("""
                CREATE TABLE park_session(id bigint,tenant_id bigint,project_id bigint,status varchar,monthly_overflow boolean,
                  vehicle_type varchar,entry_at timestamp,exit_at timestamp,entry_lane_id bigint,exit_lane_id bigint)
                """).update();
        db.sql("CREATE TABLE park_device_message(tenant_id bigint,project_id bigint,device_id bigint,event_id varchar,normalized_payload varchar,topic varchar)").update();
        db.sql("CREATE TABLE system_users(id bigint,tenant_id bigint,nickname varchar,username varchar)").update();
        db.sql("INSERT INTO system_users VALUES(7,1,'Alice','a'),(8,1,'Bob','b')").update();
        db.sql("CREATE TABLE park_desk_release(passage_id bigint,tenant_id bigint,project_id bigint,session_id bigint,operator_id bigint,method varchar,released_at timestamp)").update();
        db.sql("CREATE TABLE park_order(session_id bigint,tenant_id bigint,project_id bigint,status varchar,paid_cents bigint,due_cents bigint)").update();
        db.sql("CREATE TABLE park_lane(id bigint,tenant_id bigint,project_id bigint,name varchar,area_id bigint)").update();
        for (String table : new String[]{"park_area","park_device"}) {
            db.sql("CREATE TABLE " + table + "(id bigint,tenant_id bigint,project_id bigint,name varchar)").update();
        }
        db.sql("INSERT INTO park_area VALUES(7,1,2,'north')").update();
        db.sql("INSERT INTO park_lane VALUES(3,1,2,'in',7),(4,1,2,'out',8)").update();
        db.sql("""
                INSERT INTO park_session VALUES
                  (10,1,2,'EXITED',false,'TEMPORARY','2026-12-20 23:00:00','2026-12-21 01:00:00',3,4),
                  (11,1,2,'PENDING_ENTRY',false,'MONTHLY','2026-12-21 12:00:00',null,3,null)
                """).update();
        db.sql("ALTER TABLE park_session ADD promoted_at TIMESTAMP").update();
        db.sql("INSERT INTO park_order VALUES(10,1,2,'PAID',500,0),(10,2,2,'UNPAID',0,800)").update();
        db.sql("""
                INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,session_id,lane_id) VALUES
                  (1,1,2,'TEST1',false,10,4),(2,1,2,'TEST1',false,11,3),(3,1,2,'TEST2',false,null,4),
                  (4,1,2,'TEST1',true,10,4),(5,2,2,'TEST1',false,10,4),(6,1,3,'TEST1',false,10,4)
                """).update();
        var access = mock(ProjectAccess.class);
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,false,Set.of(2L)));
        var reads = new ParkingReadService(db,access);
        var page = new PageParam();
        var any = new PassageFilter(null,null,null,null,null,null);
        var all = reads.passages(2,page,any,false,true);
        assertEquals(4L,all.getTotal());
        assertEquals(4L,all.getList().getFirst().get("id"));
        assertEquals(true,all.getList().getFirst().get("historical"));
        assertEquals(500L,all.getList().getFirst().get("payableCents"));
        var rows = reads.passages(2,page,any,true,true);
        assertEquals(3L,rows.getTotal());
        assertEquals(3,rows.getList().size());
        assertNull(rows.getList().get(0).get("status"));
        assertNull(rows.getList().get(1).get("entryAt"));
        assertNull(rows.getList().get(1).get("exitAt"));
        var paid = rows.getList().get(2);
        assertEquals("north",paid.get("areaName"));
        assertEquals("in",paid.get("entryLaneName"));
        assertEquals("out",paid.get("exitLaneName"));
        assertEquals("2026-12-20 23:00:00.0",paid.get("entryAt").toString());
        assertEquals("2026-12-21 01:00:00.0",paid.get("exitAt").toString());
        assertEquals(500L,paid.get("payableCents"));
        assertEquals(500L,paid.get("paidCents"));
        page.setPageSize(1);
        page.setPageNo(2);
        var restricted = reads.passages(2,page,new PassageFilter("TEST1",null,null,null,null,null),true,false);
        assertEquals(2L,restricted.getTotal());
        assertEquals(1L,restricted.getList().getFirst().get("id"));
        assertFalse(restricted.getList().getFirst().containsKey("paidCents"));

        long entry = java.time.Instant.parse("2026-12-20T23:00:00Z").toEpochMilli();
        long exit = java.time.Instant.parse("2026-12-21T01:00:00Z").toEpochMilli();
        var filter = new PassageFilter("TEST1","EXITED",entry,entry,exit,exit);
        db.sql("UPDATE park_session SET exit_at='2026-12-21 01:00:00.999' WHERE id=10").update();
        assertEquals(2L,reads.passages(2,page,filter,false,true).getTotal());
        assertEquals(1L,reads.passages(2,page,filter,true,true).getTotal());
        assertEquals(0L,reads.passages(2,page,new PassageFilter(null,null,null,null,null,exit-1000),false,true).getTotal());
        assertEquals(2L,reads.passages(2,page,new PassageFilter(null,null,entry,null,null,null),false,true).getTotal());
        assertEquals(1L,reads.passages(2,page,new PassageFilter(null,"NONE",null,null,null,null),false,true).getTotal());
        assertEquals(1L,reads.passages(2,page,new PassageFilter(null,"PENDING_ENTRY",null,null,null,null),false,true).getTotal());
        assertThrows(RuntimeException.class, () -> reads.passages(2,page,new PassageFilter(null,null,exit,entry,null,null),false,true));
        assertThrows(RuntimeException.class, () -> reads.passages(2,page,new PassageFilter(null,"INVALID",null,null,null,null),false,true));

        db.sql("CREATE TABLE park_project(id bigint,tenant_id bigint,timezone varchar,deleted int,name varchar)").update();
        db.sql("INSERT INTO park_project VALUES(2,1,'Asia/Shanghai',0,'东区停车场'),(2,3,'Asia/Shanghai',0,'其他租户车场')").update();
        db.sql("ALTER TABLE park_session ADD plate_no varchar DEFAULT 'TEST1'").update();
        db.sql("UPDATE park_pass_record SET direction='ENTRY',event_type='PLATE_RECOGNITION',lane_id=3,occurred_at='2026-12-20 23:00:00' WHERE id=1").update();
        db.sql("""
                INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,direction,occurred_at,lane_id,event_type,session_id)
                VALUES (7,1,2,'CAR',false,'EXIT','2026-12-20 07:00:00',4,'PLATE_RECOGNITION',null),
                       (8,1,2,'CAR',false,'ENTRY','2026-12-20 08:00:00',3,'PLATE_RECOGNITION',null),
                       (9,1,2,'CAR',false,'ENTRY','2026-12-20 08:00:01',3,'PLATE_RECOGNITION',null),
                       (10,1,2,'CAR',false,'EXIT','2026-12-20 12:00:00',4,'PLATE_RECOGNITION',null),
                       (11,1,2,'CAR',false,'EXIT','2026-12-20 12:00:01',4,'PLATE_RECOGNITION',null),
                       (12,1,2,'CAR',false,'ENTRY','2026-12-20 13:00:00',3,'PLATE_RECOGNITION',11),
                       (13,1,3,'CAR',false,'EXIT','2026-12-20 13:01:00',4,'PLATE_RECOGNITION',null),
                       (14,2,2,'CAR',false,'EXIT','2026-12-20 13:02:00',4,'PLATE_RECOGNITION',null),
                       (15,1,2,null,false,'ENTRY','2026-12-20 13:03:00',3,'PLATE_RECOGNITION',null)
                """).update();
        db.sql("UPDATE park_session SET status='CANCELLED',plate_no='CAR' WHERE id=11").update();
        db.sql("UPDATE park_pass_record SET event_id=CONCAT('desk-',id),device_id=3 WHERE id IN (9,10,12)").update();
        db.sql("INSERT INTO park_device_message VALUES(1,2,3,'desk-9','7in','workbench/manual-plate'),"
                + "(1,2,3,'desk-10','8out','workbench/manual-plate'),(1,2,3,'desk-12',null,'camera')").update();
        assertEquals(java.util.List.of("CAR"), reads.inParkPlates(2,"ar"));
        assertTrue(reads.inParkPlates(2,"ZZ").isEmpty());
        var visits = reads.visits(2,new PageParam(),new PassageFilter("CAR",null,null,null,null,null),false,true);
        assertEquals(2L,visits.getTotal());
        var open = visits.getList().getFirst();
        assertEquals("IN_PARK",open.get("status"));
        assertEquals(12L,open.get("id"));
        assertNull(open.get("exitAt"));
        var closed = visits.getList().getLast();
        assertEquals("CAMERA",open.get("entrySource"));
        assertNull(open.get("exitSource"));
        assertEquals("MANUAL",closed.get("entrySource"));
        assertEquals("MANUAL",closed.get("exitSource"));
        assertEquals("Alice",closed.get("entryOperator"));
        assertEquals("Bob",closed.get("exitOperator"));
        assertEquals("in",closed.get("entryRemark"));
        assertEquals("out",closed.get("exitRemark"));
        assertEquals("EXITED",closed.get("status"));
        assertEquals(9L,closed.get("id"));
        assertEquals("2026-12-20 12:00:00.0",closed.get("exitAt").toString());
        assertEquals("out",closed.get("exitLaneName"));
        db.sql("UPDATE park_pass_record SET session_id=88 WHERE id=10").update();
        db.sql("INSERT INTO park_desk_release VALUES(10,1,2,88,8,'CASH',CURRENT_TIMESTAMP)").update();
        var cashVisit = reads.visits(2,new PageParam(),new PassageFilter("CAR","EXITED",null,null,null,null),false,true).getList().getFirst();
        assertEquals("CASH",cashVisit.get("releaseMethod"));
        assertEquals("Bob",cashVisit.get("releaseOperator"));
        db.sql("INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,direction,occurred_at,event_type,session_id) VALUES(10000,1,2,'ORPHAN',false,'EXIT',CURRENT_TIMESTAMP,'PLATE_RECOGNITION',89)").update();
        db.sql("INSERT INTO park_session(id,tenant_id,project_id,plate_no,status) VALUES(89,1,2,'ORPHAN','PENDING_EXIT')").update();
        db.sql("INSERT INTO park_desk_release VALUES(10000,1,2,89,8,'WAIVE',CURRENT_TIMESTAMP)").update();
        var waived = reads.visits(2,new PageParam(),new PassageFilter("ORPHAN",null,null,null,null,null),false,true).getList().getFirst();
        assertNull(waived.get("entryAt"));
        assertNotNull(waived.get("exitAt"));
        assertEquals("WAIVE",waived.get("releaseMethod"));
        db.sql("DELETE FROM park_pass_record WHERE id=10000").update();
        db.sql("""
                INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,direction,occurred_at,event_type,
                    manual_area_id,manual_operator_id,manual_remark)
                VALUES(10001,1,2,'BACKFILL',true,'ENTRY','2026-12-20 11:00:00','MANUAL_ENTRY',7,7,'ticket')
                """).update();
        db.sql("""
                INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,direction,occurred_at,event_type,decision)
                VALUES(9998,1,2,'BACKFILL',false,'ENTRY','2026-12-20 11:30:00','PLATE_RECOGNITION','RECOGNIZED_ONLY'),
                      (9999,1,2,'BACKFILL',false,'EXIT','2026-12-20 12:00:00','PLATE_RECOGNITION','NO_CHARGE')
                """).update();
        db.sql("""
                INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,direction,occurred_at,event_type,decision)
                VALUES(10100,1,2,'BACKFILL',false,'EXIT','2026-12-20 13:00:00','PLATE_RECOGNITION','CHARGE_CANCELLED')
                """).update();
        var added = reads.visits(2,new PageParam(),new PassageFilter("BACKFILL",null,null,null,null,null),false,false).getList().getFirst();
        assertEquals("north",added.get("areaName"));
        assertNull(added.get("exitAt"));
        assertEquals("2026-12-20 11:00:00.0",added.get("entryAt").toString());
        db.sql("""
                CREATE TABLE park_device_command(id bigint,tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,
                  command_type varchar,operator_id bigint,event_id varchar,simulated int,status varchar,gate_direction varchar,
                  created_at timestamp,replied_at timestamp,reason varchar,capture_image_id bigint,capture_path varchar,command_id varchar)
                """).update();
        db.sql("""
                INSERT INTO park_device_command VALUES
                (1,1,2,3,3,'HX_OPEN',7,NULL,0,'EXECUTED','ENTRY',CURRENT_TIMESTAMP,NULL,'desk',12,NULL,'one'),
                (2,1,2,4,3,'QY_OPEN',8,NULL,0,'FAILED','EXIT',CURRENT_TIMESTAMP,NULL,'desk',NULL,NULL,'two'),
                (3,1,2,3,3,'HX_OPEN',7,'plate',0,'EXECUTED','ENTRY',CURRENT_TIMESTAMP,NULL,'plate',NULL,NULL,'auto'),
                (4,1,2,3,3,'HX_CLOSE',7,NULL,0,'EXECUTED','ENTRY',CURRENT_TIMESTAMP,NULL,'close',NULL,NULL,'close'),
                (5,1,3,3,3,'HX_OPEN',7,NULL,0,'EXECUTED','ENTRY',CURRENT_TIMESTAMP,NULL,'desk',NULL,NULL,'other')
                """).update();
        assertEquals(2L,reads.manualGates(2,new PageParam(),null,null,null,null,false).getTotal());
        var gates = reads.manualGates(2,new PageParam(),"Alice","ENTRY",null,null,true);
        assertEquals(1L,gates.getTotal());
        assertEquals(12L,gates.getList().getFirst().get("imageId"));
        assertEquals(1L,reads.manualGates(2,new PageParam(),null,null,null,null,true).getTotal());
        db.sql("UPDATE park_pass_record SET popup_timeout_at=CURRENT_TIMESTAMP WHERE id IN (9999,10001)").update();
        var feed = reads.workbenchPassages(2,new PageParam(),false).getList();
        assertNotNull(feed.getFirst().get("popupTimeoutAt"));
        assertNotNull(feed.get(1).get("exitTimeoutAt"));
        assertNull(feed.get(1).get("popupTimeoutAt"));
        assertEquals(10001L,feed.getFirst().get("id"));
        assertNull(feed.getFirst().get("exitAt"));
        db.sql("DELETE FROM park_pass_record WHERE id=10100").update();
        assertEquals("MANUAL",feed.getFirst().get("entrySource"));
        assertEquals("Alice",feed.getFirst().get("entryOperator"));
        assertEquals(9998L,feed.get(1).get("id"));
        assertEquals("CAMERA",feed.get(1).get("exitSource"));
        assertNotNull(feed.get(1).get("exitAt"));
        assertEquals("NO_CHARGE",feed.get(1).get("exitDecision"));
        db.sql("""
                INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,direction,occurred_at,event_type,decision)
                VALUES(10002,1,2,'OTHER',false,'ENTRY',CURRENT_TIMESTAMP,'PLATE_RECOGNITION','PENDING_ENTRY'),
                      (10003,1,2,'BACKFILL',false,'EXIT',CURRENT_TIMESTAMP,'PLATE_RECOGNITION','PAYMENT_REQUIRED'),
                      (10004,1,2,'BACKFILL',false,'EXIT',CURRENT_TIMESTAMP,'PLATE_RECOGNITION','PENDING_EXIT')
                """).update();
        var updated=reads.workbenchPassages(2,new PageParam(),true).getList();
        assertEquals(10001L,updated.getFirst().get("id"));
        assertEquals("PENDING_EXIT",updated.getFirst().get("exitDecision"));
        assertNotNull(updated.getFirst().get("exitAt"));
        assertEquals(10002L,updated.get(1).get("id"));
        assertEquals(2,updated.stream().filter(r -> "BACKFILL".equals(r.get("plateNo"))).count());
        db.sql("DELETE FROM park_pass_record WHERE id BETWEEN 10002 AND 10004").update();
        db.sql("DELETE FROM park_pass_record WHERE id IN (9998,9999)").update();
        assertEquals("MANUAL",added.get("entrySource"));
        assertEquals("Alice",added.get("entryOperator"));
        assertEquals("ticket",added.get("entryRemark"));
        db.sql("DELETE FROM park_pass_record WHERE id=10001").update();
        assertEquals(1L,reads.visits(2,new PageParam(),new PassageFilter("CAR","IN_PARK",null,null,null,null),true,true).getTotal());
        assertEquals(1L,reads.visits(2,new PageParam(),new PassageFilter("CAR","EXITED",null,null,null,null),true,true).getTotal());
        db.sql("UPDATE park_pass_record SET image_id=61,plate_image_id=62,vehicle_type='TEMPORARY' WHERE id=12").update();
        long arrival = java.time.Instant.parse("2026-12-20T13:00:00Z").toEpochMilli();
        var parked = new InParkFilter("CAR",arrival,arrival);
        var inPark = reads.inPark(2,new PageParam(),parked,true);
        assertEquals(1L,inPark.getTotal());
        var vehicle = inPark.getList().getFirst();
        assertEquals("CAR",vehicle.get("plateNo"));
        assertTrue(vehicle.containsKey("plateColor"));
        assertEquals("TEMPORARY",vehicle.get("vehicleType"));
        assertEquals("IN_PARK",vehicle.get("status"));
        assertEquals("东区停车场",vehicle.get("projectName"));
        assertEquals("north",vehicle.get("areaName"));
        assertEquals(open.get("entryAt"),vehicle.get("entryAt"));
        assertEquals(61L,vehicle.get("imageId"));
        assertEquals(62L,vehicle.get("plateImageId"));
        assertFalse(vehicle.containsKey("paidCents"));
        assertFalse(reads.inPark(2,new PageParam(),parked,false).getList().getFirst().containsKey("imageId"));
        assertEquals(0L,reads.inPark(2,new PageParam(),new InParkFilter("TEST1",null,null),true).getTotal());
        assertEquals(0L,reads.inPark(2,new PageParam(),new InParkFilter("CAR",null,arrival-1000),true).getTotal());
        assertEquals(0L,reads.inPark(2,new PageParam(),new InParkFilter("CAR",arrival+1000,null),true).getTotal());
        assertThrows(RuntimeException.class, () -> reads.inPark(2,new PageParam(),new InParkFilter(null,arrival,arrival-1000),true));
        var export = new PassageExportService(reads,db);
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(export.exportInPark(2,parked,true)))) {
            var sheet = book.getSheetAt(0);
            assertEquals(1,sheet.getLastRowNum());
            assertEquals(7,sheet.getRow(0).getPhysicalNumberOfCells());
            assertEquals("车场名称",sheet.getRow(0).getCell(3).getStringCellValue());
            assertEquals("东区停车场",sheet.getRow(1).getCell(3).getStringCellValue());
            assertEquals("2026-12-20T21:00",sheet.getRow(1).getCell(5).getLocalDateTimeCellValue().toString());
            assertEquals("全景、车牌特写",sheet.getRow(1).getCell(6).getStringCellValue());
        }
        db.sql("""
                INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,direction,occurred_at,lane_id,event_type)
                SELECT X,1,2,CONCAT('CAR-',X),false,'ENTRY','2026-12-20 13:00:00.999',3,'PLATE_RECOGNITION' FROM SYSTEM_RANGE(2000,2499)
                """).update();
        assertEquals(501L,reads.inPark(2,new PageParam(),parked,true).getTotal());
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(export.exportInPark(2,parked,false)))) {
            var sheet = book.getSheetAt(0);
            assertEquals(501,sheet.getLastRowNum());
            assertEquals(6,sheet.getRow(0).getPhysicalNumberOfCells());
            assertEquals("CAR",sheet.getRow(501).getCell(0).getStringCellValue());
        }
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(export.export(2,filter,true,false)))) {
            var sheet = book.getSheetAt(0);
            assertEquals(1,sheet.getLastRowNum());
            assertEquals("车场名称",sheet.getRow(0).getCell(4).getStringCellValue());
            assertEquals("停车区域",sheet.getRow(0).getCell(5).getStringCellValue());
            assertEquals("东区停车场",sheet.getRow(1).getCell(4).getStringCellValue());
            assertEquals("north",sheet.getRow(1).getCell(5).getStringCellValue());
            assertEquals("免费原因",sheet.getRow(0).getCell(11).getStringCellValue());
            assertEquals("已出场",sheet.getRow(1).getCell(3).getStringCellValue());
            assertEquals("2026-12-21T07:00",sheet.getRow(1).getCell(6).getLocalDateTimeCellValue().toString());
            assertEquals("停车时长（分钟）",sheet.getRow(0).getCell(10).getStringCellValue());
            // 7200.999 seconds, displayed to two decimal places in minutes.
            assertEquals(120.02,sheet.getRow(1).getCell(10).getNumericCellValue());
        }
        db.sql("""
                INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,direction,occurred_at,lane_id,event_type)
                SELECT X,1,2,CONCAT('TEST1-',X),true,'ENTRY','2026-12-20 23:00:00',3,'PLATE_RECOGNITION' FROM SYSTEM_RANGE(100,601)
                """).update();
        db.sql("""
                INSERT INTO park_pass_record(id,tenant_id,project_id,plate_no,historical,direction,occurred_at,lane_id,event_type)
                SELECT X+1000,1,2,CONCAT('TEST1-',X),true,'EXIT','2026-12-21 01:00:00',4,'PLATE_RECOGNITION' FROM SYSTEM_RANGE(100,601)
                """).update();
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(export.export(2,filter,false,true)))) {
            var sheet = book.getSheetAt(0);
            assertEquals(503,sheet.getLastRowNum());
            for (var cell : sheet.getRow(0)) assertNotEquals("处理结果",cell.getStringCellValue());
            assertEquals("东区停车场",sheet.getRow(503).getCell(4).getStringCellValue());
            assertEquals(5.0,sheet.getRow(503).getCell(12).getNumericCellValue());
            assertEquals(5.0,sheet.getRow(503).getCell(11).getNumericCellValue());
            assertEquals("是",sheet.getRow(502).getCell(19).getStringCellValue());
        }
    }
}
