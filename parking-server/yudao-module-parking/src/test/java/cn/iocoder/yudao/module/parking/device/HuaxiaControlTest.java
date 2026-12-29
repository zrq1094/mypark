package cn.iocoder.yudao.module.parking.device;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.device.service.HuaxiaControlService;
import cn.iocoder.yudao.module.parking.device.service.CameraLedService;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.mqtt.MqttTransport;
import cn.iocoder.yudao.module.parkingdevice.service.DeviceCommandService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class HuaxiaControlTest {
    public static LocalDateTime utc(int precision) { return LocalDateTime.now(ZoneOffset.UTC); }

    private static void assertPrompt(String hex, boolean audio, String... lines) throws Exception {
        var frame = java.nio.ByteBuffer.wrap(HexFormat.of().parseHex(hex));
        assertEquals(0x6F,frame.get(4));
        assertEquals(lines.length,frame.get(8));
        frame.position(9);
        for (int i=0;i<lines.length;i++) {
            assertEquals(i,frame.get());
            frame.position(frame.position()+10);
            byte[] text = new byte[Byte.toUnsignedInt(frame.get())];
            frame.get(text);
            assertEquals(lines[i],new String(text,"GBK"));
            assertEquals(i==lines.length-1 ? 0 : 13,frame.get());
        }
        assertEquals(10,frame.get());
        byte[] voice = new byte[Byte.toUnsignedInt(frame.get())];
        frame.get(voice);
        assertEquals(audio ? String.join(",",Arrays.stream(lines).filter(line -> !line.isEmpty()).toList()) : "", new String(voice,"GBK"));
        assertEquals(0,frame.get());
        assertEquals(2,frame.remaining());
    }

    @Test void manualExitUsesVerifiedRelayWithoutAutomaticPassageInput() throws Exception {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:deskExit;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE ALIAS UTC_TIMESTAMP FOR 'cn.iocoder.yudao.module.parking.device.HuaxiaControlTest.utc'").update();
        db.sql("""
                CREATE TABLE park_device_command(id bigint auto_increment primary key,command_id varchar,event_id varchar,
                  tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,operator_id bigint,plate_no varchar,
                  command_type varchar,reason varchar,payload varchar,status varchar,simulated int,result varchar,
                  created_at timestamp,attempted_at timestamp,expires_at timestamp,replied_at timestamp,published_at timestamp)
                """).update();
        db.sql("CREATE TABLE park_gate_log(tenant_id bigint,project_id bigint,lane_id bigint,command_id varchar,operator_id bigint,reason varchar,simulated int,result varchar,operated_at timestamp)").update();

        db.sql("CREATE TABLE park_device AS SELECT 6 id,1 tenant_id,2 project_id,4 lane_id,'QY001' code,'QY' brand,1 enabled,1 online,'PRIMARY' position,0 deleted").update();
        db.sql("CREATE TABLE park_pass_record(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,event_id varchar,plate_no varchar,direction varchar,historical int,decision varchar)").update();
        db.sql("CREATE TABLE park_device_message(tenant_id bigint,project_id bigint,device_id bigint,event_id varchar,event_type varchar,result varchar,topic varchar)").update();
        var camera = new DeviceContext(6,1,2,4,"QY001","QY","","4.23","","EXIT",true,true,false,"FK","Product1");
        var json = new ObjectMapper();
        var commands = new DeviceCommandService(db,null,json,"prod");
        var data = json.createObjectNode().put("plateNo","TEST").put("source","WORKBENCH").put("operatorId",7);
        var event = new DeviceEvent(camera,"desk-test",EventType.PLATE_RECOGNITION,Instant.now(),false,data);
        assertFalse(commands.manualGateReady(camera));
        db.sql("INSERT INTO park_device_command(tenant_id,project_id,lane_id,device_id,simulated,status,command_type,result) VALUES(1,2,4,6,0,'EXECUTED','QY_VERSION','SN QY001')").update();
        assertTrue(commands.manualGateReady(camera));
        assertNull(commands.enqueueLaneOpen(event,"EXIT_FREE",null));
        assertNull(commands.enqueueLaneOpen(event,"MANUAL_EXIT_FREE",8L));
        assertNotNull(commands.enqueueLaneOpen(event,"MANUAL_EXIT_FREE",7L));
        db.sql("INSERT INTO park_pass_record VALUES(1,2,4,6,'desk-test','TEST','EXIT',0,'PENDING_EXIT')").update();
        var store = mock(DeviceStore.class);
        when(store.byId(6)).thenReturn(Optional.of(camera));
        var mqtt = mock(MqttTransport.class);
        var dispatcher = new cn.iocoder.yudao.module.parkingdevice.service.CommandDispatcher(db,store,null,commands,mqtt,json,90,14,"prod");
        for (int i=0;i<2;i++) org.springframework.test.util.ReflectionTestUtils.invokeMethod(dispatcher,"dispatchLaneOpens");
        verify(mqtt,times(1)).publishOnce(any(),anyLong());
        db.sql("UPDATE park_device_command SET lane_id=3 WHERE command_type='QY_VERSION'").update();
        assertTrue(commands.manualGateReady(camera));
        db.sql("UPDATE park_device_command SET result='SN OLD'").update();
        assertFalse(commands.manualGateReady(camera));
    }

    @Test void huaxiaMoveReusesOnlyMatchingCommunicationEvidence() {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:hxMove;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_device AS SELECT 6 id,1 tenant_id,2 project_id,4 lane_id,'HX001' code,'HX' brand,1 enabled,1 online,'PRIMARY' position,0 deleted").update();
        db.sql("CREATE TABLE park_device_command(tenant_id bigint,project_id bigint,device_id bigint,lane_id bigint,command_id varchar,command_type varchar,result varchar,status varchar,simulated int)").update();
        db.sql("CREATE TABLE park_device_message(tenant_id bigint,project_id bigint,device_id bigint,event_id varchar,event_type varchar,result varchar,topic varchar)").update();
        db.sql("INSERT INTO park_device_command VALUES(1,2,6,3,'version','HX_VERSION','ok','EXECUTED',0)").update();
        var camera = new DeviceContext(6,1,2,4,"HX001","HX","","1.21","","EXIT",true,true,false,"S100");
        var commands = new DeviceCommandService(db,null,new ObjectMapper(),"prod");
        assertFalse(commands.manualGateReady(camera));
        db.sql("INSERT INTO park_device_message VALUES(1,2,6,'version','COMMAND_REPLY','PROCESSED','/device/HX002/update')").update();
        assertFalse(commands.manualGateReady(camera));
        db.sql("UPDATE park_device_message SET topic='/device/HX001/update'").update();
        assertTrue(commands.manualGateReady(camera));
    }

    @Test void vzPassageNeedsMatchingExecutedOpen() throws Exception {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:vzPass;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE ALIAS UTC_TIMESTAMP FOR 'cn.iocoder.yudao.module.parking.device.HuaxiaControlTest.utc'").update();
        db.sql("CREATE TABLE park_camera_lane_control(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,serial varchar,enabled_at timestamp)").update();
        db.sql("INSERT INTO park_camera_lane_control VALUES(1,2,4,5,'VZ001','2020-01-01')").update();
        db.sql("CREATE TABLE park_lane AS SELECT 4 id,1 tenant_id,2 project_id,'ENTRY' direction,0 deleted,1 enabled,TIMESTAMP '2020-01-01 00:00:00' auto_gate_enabled_at").update();
        db.sql("CREATE TABLE park_device AS SELECT 5 id,1 tenant_id,2 project_id,4 lane_id,'VZ001' code,'VZ' brand,1 enabled,'PRIMARY' position,0 deleted").update();
        db.sql("""
                CREATE TABLE park_device_command(id bigint auto_increment primary key,command_id varchar,event_id varchar,
                  tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,operator_id bigint,plate_no varchar,
                  command_type varchar,reason varchar,payload varchar,status varchar,simulated int,result varchar,
                  created_at timestamp,attempted_at timestamp,expires_at timestamp,replied_at timestamp,published_at timestamp)
                """).update();
        db.sql("CREATE TABLE park_gate_log(tenant_id bigint,project_id bigint,lane_id bigint,command_id varchar,operator_id bigint,reason varchar,simulated int,result varchar,operated_at timestamp)").update();
        var vz = new DeviceContext(5,1,2,4,"VZ001","VZ","","1.0","","ENTRY",true,true,true,"S100");
        var json = new ObjectMapper();
        var commands = new DeviceCommandService(db,null,json,"prod");
        var ledger = new cn.iocoder.yudao.module.parking.session.dal.ParkingLedger(db);
        var plate = json.createObjectNode().put("plateNo","湘A12345");
        var recognition = new DeviceEvent(vz,"rec",EventType.PLATE_RECOGNITION,Instant.now(),false,plate);
        db.sql("UPDATE park_lane SET direction='EXIT'").update();
        assertNull(commands.enqueueLaneOpen(recognition,"ENTRY_TEMPORARY",null));
        db.sql("UPDATE park_lane SET direction='ENTRY'").update();
        var id = commands.enqueueLaneOpen(recognition,"ENTRY_TEMPORARY",null);
        assertNotNull(id);
        assertNull(commands.enqueueLaneOpen(recognition,"ENTRY_TEMPORARY",null));
        db.sql("UPDATE park_device_command SET attempted_at=UTC_TIMESTAMP(3) WHERE command_id=?").param(id).update();
        var passage = new DeviceEvent(vz,"pass",EventType.PASSAGE_CONFIRMED,Instant.now(),false,plate.put("triggerType",67));
        assertFalse(ledger.commandExecuted(passage,id));
        var ack = json.createObjectNode().put("status","ok").put("cmd","gpio_out").put("code",200);
        assertTrue(commands.huaxiaReply(new DeviceEvent(vz,id,EventType.COMMAND_REPLY,Instant.now(),false,ack)));
        assertTrue(ledger.commandExecuted(passage,id));
        plate.put("plateNo","湘B12345");
        assertFalse(ledger.commandExecuted(passage,id));
    }

    @Test void verifiedCameraFollowsCurrentLaneWithoutSeparateAuthorization() {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:qyEntryOnly;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE ALIAS UTC_TIMESTAMP FOR 'cn.iocoder.yudao.module.parking.device.HuaxiaControlTest.utc'").update();
        db.sql("CREATE TABLE park_device AS SELECT 5 id,1 tenant_id,2 project_id,4 lane_id,'SN1' code,'QY' brand,'' model,'4.23' protocol_version,'' firmware_version,1 enabled,1 online,'FK' board_type,CAST('PRIMARY' AS VARCHAR(12)) position,0 deleted").update();
        db.sql("CREATE TABLE park_lane AS SELECT 4 id,1 tenant_id,2 project_id,7 area_id,'ENTRY' direction,0 deleted,1 enabled,CAST(NULL AS TIMESTAMP) auto_gate_enabled_at").update();
        db.sql("CREATE TABLE park_project AS SELECT 2 id,1 tenant_id,0 deleted,1 enabled").update();
        db.sql("CREATE TABLE park_area AS SELECT 7 id,1 tenant_id,2 project_id,0 deleted,1 enabled").update();
        db.sql("CREATE TABLE park_qy_topic(tenant_id bigint,project_id bigint,device_id bigint,serial varchar,product_key varchar)").update();
        db.sql("CREATE TABLE park_camera_lane_control(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,serial varchar,enabled_at timestamp,qy_pass_input int,qy_pass_level int,qy_entry_gate_only int,qy_platform_exit int)").update();
        db.sql("INSERT INTO park_camera_lane_control VALUES(1,2,4,5,'SN1','2020-01-01',NULL,NULL,0,0)").update();
        db.sql("CREATE TABLE park_device_command(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,simulated int,status varchar,command_type varchar,result varchar,command_id varchar)").update();
        db.sql("CREATE TABLE park_device_message(tenant_id bigint,project_id bigint,device_id bigint,event_id varchar,event_type varchar,result varchar,topic varchar)").update();
        var store = new cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore(db);
        db.sql("INSERT INTO park_device_command VALUES(1,2,3,5,0,'EXECUTED','QY_VERSION','SN SN1','v1')").update();
        assertTrue(store.bySerial("SN1").orElseThrow().liveGate());
        db.sql("INSERT INTO park_lane VALUES(8,1,2,7,'EXIT',0,1,NULL)").update();
        db.sql("UPDATE park_device SET lane_id=8").update();
        assertEquals(8,store.byId(5).orElseThrow().laneId());
        db.sql("UPDATE park_device SET position='AUXILIARY'").update();
        assertTrue(store.bySerial("SN1").orElseThrow().auxiliary());
        assertFalse(store.byId(5).orElseThrow().liveGate());
        db.sql("UPDATE park_device SET position='SECONDARY'").update();
        assertFalse(store.byId(5).orElseThrow().liveGate());
        db.sql("UPDATE park_device SET position='PRIMARY'").update();
        assertEquals("EXIT",store.byId(5).orElseThrow().direction());
        db.sql("UPDATE park_camera_lane_control SET serial='PREVIOUS'").update();
        assertTrue(store.byId(5).orElseThrow().liveGate());
        db.sql("UPDATE park_lane SET direction='ENTRY'").update();
        db.sql("UPDATE park_device_command SET result='SN OTHER'").update();
        assertFalse(store.byId(5).orElseThrow().liveGate());
    }

    @Test void qianyiSensorNeedsMatchingAcknowledgedOpen() throws Exception {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:qyPass;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE ALIAS UTC_TIMESTAMP FOR 'cn.iocoder.yudao.module.parking.device.HuaxiaControlTest.utc'").update();
        db.sql("CREATE TABLE park_camera_lane_control(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,serial varchar,enabled_at timestamp,qy_pass_input int,qy_pass_level int)").update();
        db.sql("INSERT INTO park_camera_lane_control VALUES(1,2,4,5,'SN1','2020-01-01',3,1)").update();
        db.sql("CREATE TABLE park_lane AS SELECT 4 id,1 tenant_id,2 project_id,'ENTRY' direction,0 deleted,1 enabled,TIMESTAMP '2020-01-01 00:00:00' auto_gate_enabled_at").update();
        db.sql("CREATE TABLE park_device AS SELECT 5 id,1 tenant_id,2 project_id,4 lane_id,'SN1' code,'QY' brand,1 enabled,'PRIMARY' position,0 deleted").update();
        db.sql("""
                CREATE TABLE park_device_command(id bigint auto_increment primary key,command_id varchar,event_id varchar,
                  tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,operator_id bigint,plate_no varchar,
                  command_type varchar,reason varchar,payload varchar,status varchar,simulated int,result varchar,
                  created_at timestamp,attempted_at timestamp,expires_at timestamp,replied_at timestamp,published_at timestamp)
                """).update();
        db.sql("CREATE TABLE park_gate_log(tenant_id bigint,project_id bigint,lane_id bigint,command_id varchar,operator_id bigint,reason varchar,simulated int,result varchar,operated_at timestamp)").update();
        var d = new DeviceContext(5,1,2,4,"SN1","QY","","4.23","","ENTRY",true,true,true,"S100");
        var json = new ObjectMapper();
        var commands = new DeviceCommandService(db,null,json,"prod");
        var ledger = new cn.iocoder.yudao.module.parking.session.dal.ParkingLedger(db);
        var driver = new cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiDriver();
        var root = json.createObjectNode().put("cmd","result").put("msg_id","1646717165576ESXhd2F")
                .put("sn","SN1").put("inout","in").put("plate_num","粤BD12345").put("trigger_type","video").put("type","online")
                .put("utc_ts",Instant.now().getEpochSecond());
        var recognition = driver.decode(d,"aiot/plate/SN1",json.writeValueAsBytes(root)).get(0);
        assertFalse(recognition.observationOnly());
        assertTrue(driver.decode(d,"aiot/plate/SN1",json.writeValueAsBytes(root.put("trigger_type","swtrigger"))).get(0).observationOnly());
        var id = commands.enqueueLaneOpen(recognition,"ENTRY_TEMPORARY",null);
        assertNotNull(id);
        assertTrue(db.sql("SELECT payload FROM park_device_command").query(String.class).single().contains("iooutput"));
        db.sql("UPDATE park_device_command SET attempted_at=UTC_TIMESTAMP(3)").update();
        db.sql("CREATE TABLE park_session(tenant_id bigint,project_id bigint,command_id varchar,plate_no varchar,status varchar)").update();
        db.sql("INSERT INTO park_session VALUES(1,2,?,'粤BD12345','PENDING_ENTRY')").param(id).update();
        var input = root.put("cmd","ioinput").put("utc_ts",Instant.now().getEpochSecond()).put("ionum",3).put("iostatus",1).put("msg_id","1646717165576ESXhd2G");
        var sensor = driver.decode(d,"aiot/plate/SN1",json.writeValueAsBytes(input)).get(0);
        assertTrue(ledger.qianyiPassage(sensor).isEmpty());
        var ack = root.put("cmd","iooutput_rsp").put("status","ok").put("msg_id",id).put("type","off");
        assertFalse(commands.huaxiaReply(driver.decode(d,"aiot/plate/SN1",json.writeValueAsBytes(ack)).get(0)));
        assertTrue(commands.huaxiaReply(driver.decode(d,"aiot/plate/SN1",json.writeValueAsBytes(ack.put("type","on"))).get(0)));
        var passage = ledger.qianyiPassage(sensor).orElseThrow();
        assertEquals("粤BD12345",passage.plateNo());
        assertTrue(ledger.commandExecuted(passage,id));
        db.sql("UPDATE park_camera_lane_control SET qy_pass_input=2").update();
        assertTrue(ledger.qianyiPassage(sensor).isEmpty());
    }

    @Test void commandRoundTrip() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:hxCommands;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db = JdbcClient.create(ds);
        db.sql("CREATE ALIAS UTC_TIMESTAMP FOR 'cn.iocoder.yudao.module.parking.device.HuaxiaControlTest.utc'").update();
        db.sql("CREATE TABLE park_device(id bigint,tenant_id bigint,project_id bigint,lane_id bigint,code varchar,brand varchar,online int,enabled int,deleted int,board_type varchar)").update();
        db.sql("INSERT INTO park_device VALUES(3,1,2,4,'HX001','HX',1,1,0,'S100')").update();
        db.sql("""
                CREATE TABLE park_device_command(id bigint auto_increment primary key,command_id varchar,capture_image_id bigint,capture_path varchar,gate_direction varchar,
                  tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,operator_id bigint,
                  command_type varchar,reason varchar,payload varchar,status varchar,simulated int,result varchar,
                  created_at timestamp,attempted_at timestamp,expires_at timestamp,replied_at timestamp,published_at timestamp)
                """).update();
        db.sql("CREATE TABLE park_gate_log(tenant_id bigint,project_id bigint,lane_id bigint,command_id varchar,operator_id bigint,reason varchar,simulated int,result varchar,operated_at timestamp)").update();
        assertTrue(db.sql("""
                SELECT 3 AS id,1 AS tenant_id,2 AS project_id,4 AS lane_id,'HX001' AS device_sn,'HX' AS brand,
                       '' AS model,'1.21' AS protocol_version,'' AS firmware_version,'ENTRY' AS direction,
                       1 AS enabled,1 AS online,1 AS lane_control,'S100' AS board_type, NULL AS qy_product, 0 AS auxiliary
                """).query(DeviceContext.class).single().liveGate());
        var access = mock(ProjectAccess.class);
        var device = new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true);
        var store = mock(DeviceStore.class);
        db.sql("CREATE TABLE park_lane_gate_rule(tenant_id bigint,project_id bigint,lane_id bigint)").update();
        db.sql("INSERT INTO park_lane_gate_rule VALUES(1,2,4)").update();
        var rules = new LaneGateRules(access,null,db);
        var mqtt = mock(MqttTransport.class);
        var json = new ObjectMapper();
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,false,Set.of(2L)));
        when(store.byId(3)).thenReturn(Optional.of(device));
        when(mqtt.isConnected()).thenReturn(true);
        var service = new HuaxiaControlService(access,store,mqtt,db,
                new TransactionTemplate(new DataSourceTransactionManager(ds)),json);
        var replies = new DeviceCommandService(db,null,json,"prod");
        try (var auth = mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            assertThrows(ServiceException.class,()->service.send(3,HuaxiaAction.OPEN,true,"test"));
            clearInvocations(mqtt);
            var aux = new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true,false,"S100",null,true);
            when(store.byId(3)).thenReturn(Optional.of(aux));
            assertThrows(ServiceException.class,()->service.controlLane(2,4,3,HuaxiaAction.OPEN,true,"test"));
            assertThrows(ServiceException.class,()->service.send(3,HuaxiaAction.VERSION,false,"test"));
            verifyNoInteractions(mqtt);
            when(store.byId(3)).thenReturn(Optional.of(device));
            String id = service.send(3,HuaxiaAction.VERSION,false,"test");
            assertThrows(ServiceException.class,()->service.send(3,HuaxiaAction.VERSION,false,"test"));
            var body = json.createObjectNode().put("cmd","ioOutputRsp").put("status","ok").put("appVer","TEST");
            var reply = new DeviceEvent(device,id,EventType.COMMAND_REPLY,Instant.now(),false,body);
            assertFalse(replies.huaxiaReply(reply));
            body.put("cmd","getVerInfoRsp");
            assertTrue(replies.huaxiaReply(reply));
            assertFalse(replies.huaxiaReply(reply));
            assertTrue(service.state(3).verified());
            db.sql("CREATE TABLE park_project(id bigint,tenant_id bigint,timezone varchar,deleted int,enabled int)").update();
            db.sql("INSERT INTO park_project VALUES(2,1,'Asia/Shanghai',0,1)").update();
            db.sql("CREATE TABLE park_month_card(area_ids varchar,id bigint,tenant_id bigint,project_id bigint,revision bigint,plate_no varchar,enabled int,starts_at timestamp,ends_at timestamp,deleted int)").update();
            db.sql("INSERT INTO park_month_card VALUES(NULL,8,1,2,3,'苏A12345,苏B12345',1,'2025-12-31 16:00:00','2099-01-01',0)").update();
            var cards = List.of(new HuaxiaControlService.Card(8,3));
            assertThrows(ServiceException.class,()->service.monthlyList(2,3,"HX001",HuaxiaAction.LIST_CLEAR,List.of(),false));
            assertThrows(ServiceException.class,()->service.monthlyList(1,3,"HX001",HuaxiaAction.LIST_ADD,cards,false));
            assertThrows(ServiceException.class,()->service.send(3,HuaxiaAction.LIST_CLEAR,true,"test"));
            for (var action : List.of(HuaxiaAction.LIST_ADD,HuaxiaAction.LIST_DELETE,HuaxiaAction.LIST_CLEAR)) {
                db.sql("UPDATE park_device_command SET created_at='2020-01-01'").update();
                boolean clear = action == HuaxiaAction.LIST_CLEAR;
                var msg = service.monthlyList(2,3,"HX001",action,clear ? List.of() : cards,clear);
                var payload = json.readTree(db.sql("SELECT payload FROM park_device_command WHERE command_id=?")
                        .param(msg).query(String.class).single());
                var data = payload.path("listData");
                assertEquals(clear ? 0 : 2,data.size());
                if (clear) {
                    assertEquals("listDelAll",payload.path("cmd").asText());
                    assertFalse(payload.has("listData"));
                } else if (action == HuaxiaAction.LIST_ADD) {
                    assertEquals("listAdd",payload.path("cmd").asText());
                    assertEquals("W",data.get(0).path("type").asText());
                    assertEquals("2026/01/01 00:00:00",data.get(0).path("startTime").asText());
                } else {
                    assertEquals("listDel",payload.path("cmd").asText());
                    assertEquals(1,data.get(1).size());
                    assertEquals("苏B12345",data.get(1).path("plateNum").asText());
                }
                body.put("cmd",payload.path("cmd").asText()+"Rsp");
                assertTrue(replies.huaxiaReply(new DeviceEvent(device,msg,EventType.COMMAND_REPLY,Instant.now(),false,body)));
            }
            assertEquals(0,db.sql("SELECT COUNT(*) FROM park_gate_log").query(Integer.class).single());
            assertTrue(service.state(3).version().contains("TEST"));
            db.sql("UPDATE park_device_command SET created_at='2020-01-01'").update();
            assertThrows(ServiceException.class,()->service.send(3,HuaxiaAction.CLOSE,false,"test"));
            assertThrows(ServiceException.class,()->service.controlLane(2,5,3,HuaxiaAction.OPEN,false,"test"));
            assertThrows(ServiceException.class,()->service.controlLane(1,4,3,HuaxiaAction.OPEN,false,"test"));
            assertThrows(ServiceException.class,()->service.controlLane(2,4,3,HuaxiaAction.VERSION,false,"test"));
            assertThrows(ServiceException.class,()->service.controlLane(2,4,3,HuaxiaAction.CLOSE,false,"test"));
            var close = service.controlLane(2,4,3,HuaxiaAction.CLOSE,true,"test");
            body.put("cmd","ioOutputRsp");
            assertTrue(replies.huaxiaReply(new DeviceEvent(device,close,EventType.COMMAND_REPLY,Instant.now(),false,body)));
            assertEquals("EXECUTED",db.sql("SELECT result FROM park_gate_log").query(String.class).single());
            assertTrue(rules.restricted(1,2,4));
            for (var action : List.of(HuaxiaAction.OPEN, HuaxiaAction.TRIGGER, HuaxiaAction.FLEET_ON,
                    HuaxiaAction.FLEET_OFF, HuaxiaAction.FLEET_STATUS)) {
                db.sql("UPDATE park_device_command SET created_at='2020-01-01'").update();
                String direct = action == HuaxiaAction.TRIGGER
                        ? service.controlLane(2,4,3,action,false,"手动触发")
                        : service.send(3, action, false, action.name());
                if (action == HuaxiaAction.TRIGGER) {
                    assertEquals("sfTrigger",json.readTree(db.sql("SELECT payload FROM park_device_command WHERE command_id=?")
                            .param(direct).query(String.class).single()).path("cmd").asText());
                    assertEquals(0,db.sql("SELECT COUNT(*) FROM park_gate_log WHERE command_id=?")
                            .param(direct).query(Integer.class).single());
                }
                body.put("cmd",action.response());
                assertTrue(replies.huaxiaReply(new DeviceEvent(device,direct,EventType.COMMAND_REPLY,Instant.now(),false,body)));
            }
            verify(mqtt,times(10)).publishOnce(any(),anyLong());
            db.sql("ALTER TABLE park_device_command ADD event_id varchar").update();
            db.sql("ALTER TABLE park_device_command ADD plate_no varchar").update();
            db.sql("UPDATE park_device_command SET created_at='2020-01-01'").update();
            db.sql("CREATE TABLE park_camera_lane_control(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,serial varchar,enabled_at timestamp)").update();
            db.sql("CREATE TABLE park_pass_record(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,event_id varchar,plate_no varchar,direction varchar,historical int,decision varchar)").update();
            db.sql("CREATE TABLE park_lane AS SELECT 4 id,1 tenant_id,2 project_id,'ENTRY' direction,0 deleted,1 enabled,CAST(NULL AS TIMESTAMP) auto_gate_enabled_at").update();
            db.sql("ALTER TABLE park_device ADD position varchar DEFAULT 'PRIMARY'").update();
            var live = new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true,true,"S100");
            when(store.byId(3)).thenReturn(Optional.of(live));
            var plate = new DeviceEvent(live,"capture",EventType.PLATE_RECOGNITION,Instant.now(),false,
                    json.createObjectNode().put("plateNo","TEST"));
            db.sql("UPDATE park_device SET lane_id=8 WHERE id=3").update();
            assertNull(replies.enqueueLaneOpen(plate,"ENTRY_TEMPORARY",null));
            db.sql("UPDATE park_device SET lane_id=4 WHERE id=3").update();
            db.sql("""
                    CREATE TABLE park_camera_led(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,
                        serial varchar,board_type varchar,enabled boolean,channel_no int,address_no int,voice boolean,seconds_on int,
                        vacancy_enabled boolean default false,vacancy_requested_at timestamp,
                        primary key(tenant_id,project_id,lane_id,device_id,serial,board_type))
                    """).update();
            db.sql("CREATE TABLE park_month_access(id bigint auto_increment,vehicle_type_id bigint,tenant_id bigint,project_id bigint,plate_no varchar,enabled int,starts_at timestamp,ends_at timestamp)").update();
            db.sql("CREATE TABLE park_vehicle(tenant_id bigint,project_id bigint,plate_no varchar,enabled int,vehicle_type_id bigint)").update();
            db.sql("CREATE TABLE park_vehicle_type(id bigint,tenant_id bigint,category varchar,deleted int,display_name varchar,entry_voice varchar,exit_voice varchar)").update();
            var scanSettings=mock(cn.iocoder.yudao.module.parking.payment.WechatSettings.class);
            var led = new CameraLedService(db,store,service,scanSettings);
            var prompt = new CameraLedService.Prompt(live,Instant.now(),"粤B12345","TEMPORARY","PENDING_ENTRY",null);
            assertTrue(led.get(3).enabled());
            led.save(3,new CameraLedService.Settings(true,2,15,true,12));
            assertEquals(2,led.get(3).channelNo());
            led.prompt(prompt);
            verify(mqtt,times(11)).publishOnce(any(),anyLong());
            String ledId = db.sql("SELECT command_id FROM park_device_command WHERE command_type='HX_LED'").query(String.class).single();
            var tx = json.readTree(db.sql("SELECT payload FROM park_device_command WHERE command_type='HX_LED'").query(String.class).single());
            assertEquals("rs485Transmit",tx.path("cmd").asText());
            assertFalse(tx.has("chn1Data"));
            var hex = tx.at("/chn2Data/0/data").asText();
            assertTrue(hex.startsWith("0F64FFFF6F"));
            assertPrompt(hex,true,"粤B12345","临时车","欢迎光临","");
            assertEquals(0,db.sql("SELECT count(*) FROM park_gate_log WHERE command_id=?").param(ledId).query(Integer.class).single());
            var open = replies.enqueueLaneOpen(plate,"ENTRY_TEMPORARY",null);
            assertNotNull(open);
            assertNull(replies.enqueueLaneOpen(plate,"ENTRY_TEMPORARY",null));
            var dispatcher = new cn.iocoder.yudao.module.parkingdevice.service.CommandDispatcher(db,store,null,replies,mqtt,json,90,14,"prod");
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(dispatcher,"dispatchLaneOpens");
            verify(mqtt,times(11)).publishOnce(any(),anyLong());
            db.sql("INSERT INTO park_pass_record VALUES(1,2,4,3,'capture','TEST','ENTRY',0,'PENDING_ENTRY')").update();
            for (int i=0;i<2;i++) org.springframework.test.util.ReflectionTestUtils.invokeMethod(dispatcher,"dispatchLaneOpens");
            verify(mqtt,times(12)).publishOnce(any(),anyLong());
            body.put("cmd","rs485TransmitRsp");
            assertTrue(replies.huaxiaReply(new DeviceEvent(live,ledId,EventType.COMMAND_REPLY,Instant.now(),false,body)));
            assertFalse(replies.huaxiaReply(new DeviceEvent(live,open,EventType.COMMAND_REPLY,Instant.now(),false,body)));
            body.put("cmd","ioOutputRsp");
            assertTrue(replies.huaxiaReply(new DeviceEvent(live,open,EventType.COMMAND_REPLY,Instant.now(),false,body)));
            assertEquals("EXECUTED",db.sql("SELECT result FROM park_gate_log WHERE command_id=?").param(open).query(String.class).single());
            db.sql("CREATE TABLE park_order(tenant_id bigint,project_id bigint,session_id bigint,plate_no varchar,due_cents bigint)").update();
            var exit = new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","EXIT",true,true,true,"S100");
            when(store.byId(3)).thenReturn(Optional.of(exit));
            db.sql("INSERT INTO park_order VALUES(1,2,8,'浙A67890',1205)").update();
            led.save(3,new CameraLedService.Settings(true,1,0,false,10));
            led.prompt(new CameraLedService.Prompt(exit,Instant.now(),"浙A67890","TEMPORARY","PAYMENT_REQUIRED",8L));
            String payment = db.sql("SELECT payload FROM park_device_command WHERE reason='PAYMENT_REQUIRED'").query(String.class).single();
            var silent = json.readTree(payment).at("/chn1Data/0/data").asText();
            assertTrue(silent.substring(0,silent.length()-4).endsWith("000A0000"));
            assertPrompt(silent,false,"临时车","浙A67890","请缴费12.05元","一路平安");
            led.save(3,new CameraLedService.Settings(true,1,0,true,10));
            db.sql("UPDATE park_order SET due_cents=1000 WHERE session_id=8").update();
            led.prompt(new CameraLedService.Prompt(exit,Instant.now(),"浙A67890","TEMPORARY","PAYMENT_REQUIRED",8L));
            String charged = db.sql("SELECT payload FROM park_device_command WHERE reason='PAYMENT_REQUIRED' ORDER BY id DESC LIMIT 1")
                    .query(String.class).single();
            assertPrompt(json.readTree(charged).at("/chn1Data/0/data").asText(),true,"临时车","浙A67890","请缴费10元","一路平安");
            when(scanSettings.page(anyLong(),anyLong())).thenReturn("https://park.example/pay");
            db.sql("ALTER TABLE park_lane ADD scan_key VARCHAR(32)").update();
            var paymentPrompt = new CameraLedService.Prompt(exit,Instant.now(),"浙A67890","TEMPORARY","PAYMENT_REQUIRED",8L);
            var words = CameraLedService.class.getDeclaredMethod("words", CameraLedService.Prompt.class);
            words.setAccessible(true);
            var format = CameraLedService.class.getDeclaredMethod("format", CameraLedService.Prompt.class, CameraLedService.Settings.class,words.getReturnType());
            format.setAccessible(true);
            for (boolean voice : List.of(false,true)) {
                String qr = (String)format.invoke(led,paymentPrompt,new CameraLedService.Settings(true,1,0,voice,12),words.invoke(led,paymentPrompt));
                byte[] bytes = HexFormat.of().parseHex(qr);
                assertEquals(0xE1,Byte.toUnsignedInt(bytes[4]));
                assertEquals(0,bytes[9],"Payment QR must remain visible until replaced");
                assertEquals(voice ? 0x81 : 0x80,Byte.toUnsignedInt(bytes[21]));
                String key=db.sql("SELECT scan_key FROM park_lane WHERE id=4").query(String.class).single();
                assertTrue(key.matches("[a-f0-9]{32}"));
                assertTrue(new String(bytes,"GBK").contains("https://park.example/pay?laneId=4#lane="+key+"\0临时车\r浙A67890\r请缴费10元\0"));
            }
            led.prompt(new CameraLedService.Prompt(exit,Instant.now(),"浙A67890","TEMPORARY","PENDING_EXIT",8L));
            String clear = db.sql("SELECT payload FROM park_device_command WHERE reason='PENDING_EXIT'").query(String.class).single();
            String clearText = new String(HexFormat.of().parseHex(json.readTree(clear).at("/chn1Data/0/data").asText()),"GBK");
            assertFalse(clearText.contains("请缴费"));
            assertTrue(clearText.indexOf("浙A67890") < clearText.indexOf("一路顺风"));
            assertTrue(clearText.indexOf("一路顺风") < clearText.indexOf("浙A67890,一路顺风"));
            assertTrue(clearText.contains("浙A67890,一路顺风"));
            when(store.byId(3)).thenReturn(Optional.of(live));
            var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
            var at = LocalDateTime.ofInstant(now,ZoneOffset.UTC);
            db.sql("INSERT INTO park_month_access(tenant_id,project_id,plate_no,enabled,starts_at,ends_at) VALUES(1,2,'粤B12345',1,?,?),(1,2,'湘A67890',1,?,?),(1,3,'湘A67890',1,?,?)")
                    .params(at.minusDays(1),at.plusDays(30),at.minusDays(1),at.plusHours(25),at.minusDays(1),at.plusDays(90)).update();
            led.save(3,new CameraLedService.Settings(true,1,0,true,10));
            db.sql("ALTER TABLE park_pass_record ADD id bigint DEFAULT 77").update();
            db.sql("ALTER TABLE park_pass_record ADD occurred_at timestamp DEFAULT '2026-01-01 10:00:00'").update();
            db.sql("ALTER TABLE park_pass_record ADD entry_deadline timestamp DEFAULT '2026-01-01 10:00:07'").update();
            led.prompt(new CameraLedService.Prompt(live,now,"粤B12345","TEMPORARY","MANUAL_REQUIRED",null,77L));
            String waiting = db.sql("SELECT payload FROM park_device_command WHERE reason='MANUAL_REQUIRED' ORDER BY id DESC LIMIT 1").query(String.class).single();
            assertEquals(7,HexFormat.of().parseHex(json.readTree(waiting).at("/chn1Data/0/data").asText())[7]);
            assertPrompt(json.readTree(waiting).at("/chn1Data/0/data").asText(),true,"临时车","粤B12345","请稍后","");
            db.sql("INSERT INTO park_vehicle_type VALUES(9,1,'MONTHLY',0,'业主车','欢迎回家','出行平安')").update();
            db.sql("UPDATE park_month_access SET vehicle_type_id=9 WHERE project_id=2").update();
            led.prompt(new CameraLedService.Prompt(live,now,"粤B12345","MONTHLY","PENDING_ENTRY",8L));
            String entry = db.sql("SELECT payload FROM park_device_command WHERE reason='PENDING_ENTRY' ORDER BY id DESC LIMIT 1").query(String.class).single();
            assertEquals(10,HexFormat.of().parseHex(json.readTree(entry).at("/chn1Data/0/data").asText())[7]);
            assertPrompt(json.readTree(entry).at("/chn1Data/0/data").asText(),true,"粤B12345","业主车","欢迎回家","");
            when(store.byId(3)).thenReturn(Optional.of(exit));
            led.prompt(new CameraLedService.Prompt(exit,now,"湘A67890","MONTHLY","PENDING_EXIT",9L));
            String monthly = db.sql("SELECT payload FROM park_device_command WHERE reason='PENDING_EXIT' ORDER BY id DESC LIMIT 1").query(String.class).single();
            assertTrue(new String(HexFormat.of().parseHex(json.readTree(monthly).at("/chn1Data/0/data").asText()),"GBK").contains("湘A67890,业主车,出行平安"));
            db.sql("DELETE FROM park_vehicle_type").update();
            led.prompt(new CameraLedService.Prompt(exit,now.minusSeconds(60),"湘A67890","MONTHLY","PENDING_EXIT",9L));
            when(store.byId(3)).thenReturn(Optional.of(live));
            when(scanSettings.page(anyLong(),anyLong())).thenReturn("https://park.example/h5/lane.html");
            var qr = led.preview(3);
            assertEquals("https://park.example/h5/lane.html?laneId=4",qr.url());
            led.save(3,new CameraLedService.Settings(false,2,15,false,10));
            assertThrows(ServiceException.class,()->led.downloadQr(3,qr));
            db.sql("UPDATE park_device_command SET status='EXECUTED',created_at='2020-01-01' WHERE command_type='HX_LED'").update();
            String qrId = led.downloadQr(3,led.preview(3));
            String payload = db.sql("SELECT payload FROM park_device_command WHERE command_id=?").param(qrId).query(String.class).single();
            var qrHex = json.readTree(payload).at("/chn2Data/0/data").asText();
            assertTrue(qrHex.startsWith("0F64FFFFE7"));
            assertTrue(new String(HexFormat.of().parseHex(qrHex),"GBK").contains(qr.url()));
            assertThrows(ServiceException.class,()->led.downloadQr(3,led.preview(3)));
            when(store.byId(3)).thenReturn(Optional.of(device));
            assertThrows(ServiceException.class,()->led.test(3));
            assertThrows(ServiceException.class,()->led.save(3,new CameraLedService.Settings(true,1,0,true,10)));
            led.prompt(prompt);
            verify(mqtt,times(19)).publishOnce(any(),anyLong());

            var fk = new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true,true,"FK");
            when(store.byId(3)).thenReturn(Optional.of(fk));
            db.sql("UPDATE park_device SET board_type='FK' WHERE id=3").update();
            assertTrue(led.get(3).enabled());
            assertEquals(100,led.get(3).addressNo());
            led.save(3,new CameraLedService.Settings(true,2,100,true,10));
            led.prompt(new CameraLedService.Prompt(fk,Instant.now(),"粤A12345","TEMPORARY","PENDING_ENTRY",null));
            String fkData = db.sql("SELECT payload FROM park_device_command WHERE command_type='HX_LED' ORDER BY id DESC LIMIT 1").query(String.class).single();
            assertTrue(json.readTree(fkData).at("/chn2Data/0/data").asText().startsWith("AA5500640029"));
            when(store.byId(3)).thenReturn(Optional.of(live));
            assertTrue(led.get(3).enabled());
            var qy = new DeviceContext(6,1,2,4,"QY001","QY","","4.23","","ENTRY",true,true,false,"S100","Product1");
            db.sql("INSERT INTO park_device VALUES(6,1,2,4,'QY001','QY',1,1,0,'S100','PRIMARY')").update();
            when(store.byId(6)).thenReturn(Optional.of(qy));
            assertThrows(ServiceException.class,()->service.send(6,HuaxiaAction.OPEN,true,"test"));
            var verify = service.send(6,HuaxiaAction.VERSION,false,"test");
            var driver = new cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiDriver();
            var state = json.createObjectNode().put("msg_id",verify)
                    .put("cmd","barrieState_rsp").put("open_state",1).put("close_state",0);
            assertTrue(replies.huaxiaReply(driver.decode(qy,"/Product1/QY001/user/update",json.writeValueAsBytes(state)).getFirst()));
            assertTrue(service.state(6).verified());
            assertFalse(replies.huaxiaReply(driver.decode(qy,"/Product1/QY001/user/update",json.writeValueAsBytes(state)).getFirst()));
            db.sql("UPDATE park_month_card SET plate_no='苏A12345,苏B12345,苏C12345,苏D12345,苏E12345,苏F12345,苏G12345,苏H12345,苏J12345,苏K12345,苏L12345' WHERE id=8").update();
            for (int part=0;part<2;part++) {
                db.sql("UPDATE park_device_command SET created_at='2020-01-01' WHERE device_id=6").update();
                var key = service.monthlyList(2,6,"QY001",HuaxiaAction.LIST_ADD,cards,false,part,11);
                var data = json.readTree(db.sql("SELECT payload FROM park_device_command WHERE command_id=?")
                        .param(key).query(String.class).single()).path("list_data");
                assertEquals(part==0 ? 10 : 1,data.size());
                assertEquals(part==0 ? "苏A12345" : "苏L12345",data.get(0).path("platenum").asText());
                assertEquals("2026/01/01 00:00:00",data.get(0).path("start").asText());
                var qyListReply = state.put("msg_id",key).put("cmd","listadd_rsp").put("status","ok");
                assertTrue(replies.huaxiaReply(driver.decode(qy,"/Product1/QY001/user/update",json.writeValueAsBytes(qyListReply)).getFirst()));
            }
            db.sql("UPDATE park_month_card SET plate_no='苏A12345,苏B12345' WHERE id=8").update();
            var vz = new DeviceContext(5,1,2,4,"VZ001","VZ","","1.0","","ENTRY",true,true,false,"S100");
            db.sql("INSERT INTO park_device VALUES(5,1,2,4,'VZ001','VZ',1,1,0,'S100','PRIMARY')").update();
            when(store.byId(5)).thenReturn(Optional.of(vz));
            assertThrows(ServiceException.class,()->service.send(5,HuaxiaAction.OPEN,true,"test"));
            var check = service.send(5,HuaxiaAction.VERSION,false,"test");
            var vzDriver = new cn.iocoder.yudao.module.parkingdevice.driver.vz.VzDriver(json);
            long seconds = Instant.now().getEpochSecond();
            var checkReply = json.createObjectNode().put("id",check).put("sn","VZ001").put("version","1.0")
                    .put("name","get_device_timestamp").put("timestamp",seconds).put("code",200);
            checkReply.putObject("payload").put("timestamp",seconds);
            var response = vzDriver.decode(vz,"device/VZ001/message/down/get_device_timestamp/reply",
                    json.writeValueAsBytes(checkReply)).getFirst();
            assertTrue(replies.huaxiaReply(response));
            assertFalse(replies.huaxiaReply(response));
            assertTrue(service.state(5).verified());
            db.sql("UPDATE park_device_command SET created_at='2020-01-01' WHERE device_id=5").update();
            var batch = service.monthlyList(2,5,"VZ001",HuaxiaAction.LIST_ADD,cards,false);
            var list = json.readTree(db.sql("SELECT payload FROM park_device_command WHERE command_id=?")
                    .param(batch).query(String.class).single()).at("/payload/body/dldb_rec");
            assertEquals(2,list.size());
            assertEquals("2026-01-01 00:00:00",list.get(0).path("enable_time").asText());

            db.sql("UPDATE park_device SET board_type='FK' WHERE id=6").update();
            var qyExit = new DeviceContext(6,1,2,4,"QY001","QY","","4.23","","EXIT",true,true,false,"FK","Product1");
            when(store.byId(6)).thenReturn(Optional.of(qyExit));
            led.save(6,new CameraLedService.Settings(true,1,100,true,10));
            var exitPrompt = new CameraLedService.Prompt(qyExit,Instant.now(),"粤A12345",null,"RECOGNIZED_ONLY",null);
            led.prompt(exitPrompt);
            String exitHex = json.readTree(db.sql("SELECT payload FROM park_device_command WHERE device_id=6 AND command_type='QY_LED'")
                    .query(String.class).single()).at("/rs485ch1_data/0/data").asText();
            assertTrue(exitHex.startsWith("AA5500640029") && exitHex.contains("AA5500640022"));
            var farewell = new CameraLedService.Prompt(qyExit,Instant.now(),"粤A12345","TEMPORARY","DESK_EXIT",42L);
            led.prompt(farewell);
            String farewellHex = json.readTree(db.sql("SELECT payload FROM park_device_command WHERE device_id=6 AND command_type='QY_LED' AND reason='DESK_EXIT'")
                    .query(String.class).single()).at("/rs485ch1_data/0/data").asText();
            var farewellFormat = HexFormat.of().withUpperCase();
            String plateHex = farewellFormat.formatHex("粤A12345".getBytes("GBK"));
            assertTrue(farewellHex.contains(plateHex+"0A0308"+farewellFormat.formatHex("一路顺风".getBytes("GBK"))));
            assertTrue(farewellHex.contains("AA55006400220009"+plateHex+"5F"));
            var qyEntry = new DeviceContext(6,1,2,4,"QY001","QY","","4.23","","ENTRY",true,true,false,"FK","Product1");
            when(store.byId(6)).thenReturn(Optional.of(qyEntry));
            db.sql("INSERT INTO park_vehicle_type VALUES(20,1,'MONTHLY',0,'默认月租','',''),(21,1,'MONTHLY',0,'贵宾车','欢迎贵宾','再见')").update();
            db.sql("INSERT INTO park_vehicle VALUES(1,2,'粤A12345',1,21)").update();
            led.prompt(new CameraLedService.Prompt(qyEntry,Instant.now(),"粤A12345","MONTHLY","DESK_ENTRY",43L));
            String welcome = json.readTree(db.sql("SELECT payload FROM park_device_command WHERE reason='DESK_ENTRY'")
                    .query(String.class).single()).at("/rs485ch1_data/0/data").asText();
            assertTrue(welcome.contains(plateHex+"0A0306"+farewellFormat.formatHex("贵宾车".getBytes("GBK"))
                    +"0A0208"+farewellFormat.formatHex("欢迎贵宾".getBytes("GBK"))));
            assertTrue(welcome.endsWith(farewellFormat.formatHex("粤A12345,贵宾车,欢迎贵宾".getBytes("GBK"))));
            when(store.byId(6)).thenReturn(Optional.of(qyExit));
            led.save(6,new CameraLedService.Settings(false,1,100,true,10));
            led.prompt(farewell);
            led.prompt(exitPrompt);
            assertEquals(5,db.sql("SELECT COUNT(*) FROM park_device_command WHERE device_id=6 AND command_type='QY_LED'").query(Integer.class).single());
            assertEquals(0,db.sql("SELECT COUNT(*) FROM park_device_command WHERE device_id=6 AND command_type='QY_OPEN'").query(Integer.class).single());
        }
    }
}
