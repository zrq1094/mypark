package cn.iocoder.yudao.module.parkingdevice;

import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiDriver;
import cn.iocoder.yudao.module.parkingdevice.handler.MessageRedactor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiCommands;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.core.registry.DriverRegistry;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.handler.DeviceInbox;
import org.springframework.context.ApplicationEventPublisher;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class QianyiDriverTest {
    final QianyiDriver driver = new QianyiDriver();
    final ObjectMapper json = new ObjectMapper();
    final DeviceContext device = new DeviceContext(1,1,1,1,"SN1","QY","","4.23","","ENTRY",true,true,false);
    final String topic = "aiot/plate/SN1";
    final String id = "1646717165576ESXhd2F";

    byte[] message(String cmd, String sn) throws Exception {
        return json.writeValueAsBytes(json.createObjectNode().put("cmd",cmd).put("sn",sn).put("msg_id",id)
                .put("subtopic","device/plate/SN1").put("pubtopic",topic));
    }

    @Test void auxiliaryRecordsOnceWithoutBusinessEvents() throws Exception {
        var device = new DeviceContext(1,1,1,1,"SN1","QY","","4.23","","EXIT",true,true,false,"S100",null,true);
        var store = mock(DeviceStore.class);
        var publisher = mock(ApplicationEventPublisher.class);
        when(store.bySerial("SN1")).thenReturn(java.util.Optional.of(device));
        when(store.inbound(any(),eq(topic),eq(0),anyString(),anyString(),eq("PROCESSED"))).thenReturn(true,false);
        var inbox = new DeviceInbox(store,new DriverRegistry(java.util.List.of(driver)),null,publisher,
                new MessageRedactor(json),json);
        var payload = json.writeValueAsBytes(json.createObjectNode().put("cmd","result").put("msg_id",id)
                .put("type","online").put("plate_num","粤BD12345").put("utc_ts",Instant.now().getEpochSecond()));
        var ack = inbox.receive(topic,0,payload);
        assertNotNull(ack);
        assertArrayEquals(ack.payload(),inbox.receive(topic,0,payload).payload());
        verify(store).recognition(eq(device),anyString(),eq("粤BD12345"),eq("RECOGNIZED"),eq(false),any());
        verifyNoInteractions(publisher);
        assertFalse(device.liveGate());
    }

    @Test void duplicateIsAcknowledgedWithoutRepublishing() throws Exception {
        var store = mock(DeviceStore.class);
        var publisher = mock(ApplicationEventPublisher.class);
        when(store.bySerial("SN1")).thenReturn(java.util.Optional.of(device));
        when(store.inbound(any(),eq(topic),eq(0),anyString(),anyString(),eq("PROCESSED"))).thenReturn(true,false);
        var inbox = new DeviceInbox(store,new DriverRegistry(java.util.List.of(driver)),null,publisher,
                new MessageRedactor(json),json);
        var payload = json.writeValueAsBytes(json.createObjectNode().put("cmd","result").put("msg_id",id)
                .put("type","online").put("plate_num","粤BD12345").put("utc_ts",Instant.now().getEpochSecond()));
        var ack = inbox.receive(topic,0,payload);
        assertNotNull(ack);
        assertArrayEquals(ack.payload(),inbox.receive(topic,0,payload).payload());
        verify(publisher).publishEvent(any(DeviceEvent.class));
        assertNull(inbox.receive("parking/SN1/up/result",1,payload));
        assertNotNull(inbox.receive("/serverAll",1,message("camera_register","SN1")));
    }

    @Test void whitelistAndDisplay() throws Exception {
        var d = new DeviceContext(1,1,1,1,"SN1","QY","","4.23","","ENTRY",true,true,true,"S100");
        var p = new HuaxiaAction.Plate("粤BD12345","2026/01/01 00:00:00","2027/01/01 00:00:00");
        var now = Instant.now();
        var add = QianyiCommands.encode(json,d,HuaxiaAction.LIST_ADD,id,now,0,null,List.of(p));
        assertEquals("device/plate/SN1",add.topic());
        assertEquals(p.startTime(),json.readTree(add.payload()).at("/list_data/0/start").asText());
        assertThrows(IllegalArgumentException.class,()->QianyiCommands.encode(json,d,HuaxiaAction.LIST_ADD,id,now,0,null,java.util.Collections.nCopies(11,p)));
        var del = QianyiCommands.encode(json,d,HuaxiaAction.LIST_DELETE,id,now,0,null,List.of(p));
        assertEquals("W",json.readTree(del.payload()).path("type").asText());
        var clear = QianyiCommands.encode(json,d,HuaxiaAction.LIST_CLEAR,id,now,0,null,List.of());
        assertEquals("listdeleteall",json.readTree(clear.payload()).path("cmd").asText());
        var led = QianyiCommands.encode(json,d,HuaxiaAction.LED,id,now,2,"AA5500",null);
        assertEquals("AA5500",json.readTree(led.payload()).at("/rs485ch2_data/0/data").asText());
        var state = json.createObjectNode().put("cmd","barrieState_rsp").put("msg_id",id).put("sn","SN1")
                .put("open_state",1).put("close_state",0);
        assertEquals("ok",driver.decode(d,topic,json.writeValueAsBytes(state)).get(0).data().path("status").asText());
    }

    @Test void standardTopics() throws Exception {
        var up = "/Product1/SN1/user/update";
        var down = "/Product1/SN1/user/get";
        var packet = json.createObjectNode().put("cmd","camera_register").put("sn","SN1").put("msg_id",id)
                .put("product_key","Product1").put("pubtopic",up).put("subtopic",down);
        var registered = driver.decode(device,"/serverAll",json.writeValueAsBytes(packet)).getFirst();
        assertEquals(down,driver.response(registered).topic());
        packet.put("subtopic","/Other/SN1/user/get");
        assertThrows(ProtocolException.class,()->driver.decode(device,"/serverAll",json.writeValueAsBytes(packet)));
        var store = mock(DeviceStore.class);
        when(store.bySerial("SN1")).thenReturn(java.util.Optional.of(device));
        when(store.inbound(any(),eq(up),eq(0),anyString(),anyString(),eq("PROCESSED"))).thenReturn(true);
        var inbox = new DeviceInbox(store,new DriverRegistry(List.of(driver)),null,mock(ApplicationEventPublisher.class),
                new MessageRedactor(json),json);
        var heart = message("mqtt_herat","SN1");
        assertNull(inbox.receive(up,0,heart));
        verify(store).seen(argThat(e -> e.eventType()==EventType.HEARTBEAT && "Product1".equals(e.data().path("qyProduct").asText())));
        assertThrows(ProtocolException.class,()->driver.decode(device,"/Product1/SN2/user/update",heart));
        var d = new DeviceContext(1,1,1,1,"SN1","QY","","4.23","","ENTRY",true,true,false,"NONE","Product1");
        assertEquals(down,QianyiCommands.encode(json,d,HuaxiaAction.VERSION,id,Instant.now(),0,null,null).topic());
        assertThrows(ProtocolException.class,()->driver.decode(d,"/Other/SN1/user/update",message("rs485_rsp","SN1")));
    }

    @Test void standardFirmwareOmitsSerialOnlyOnBoundTopic() throws Exception {
        String up="/Product1/SN1/user/update";
        var d = new DeviceContext(1,1,1,1,"SN1","QY","","4.23","","ENTRY",true,true,false,"NONE","Product1");
        var state = json.createObjectNode().put("cmd","barrieState_rsp").put("msg_id",id)
                .put("open_state",1).put("close_state",1);
        byte[] payload = json.writeValueAsBytes(state);
        assertEquals("ok",driver.decode(d,up,payload).getFirst().data().path("status").asText());
        assertThrows(ProtocolException.class,()->driver.decode(device,up,payload));
        assertThrows(ProtocolException.class,()->driver.decode(d,"/Other/SN1/user/update",payload));
        assertThrows(ProtocolException.class,()->driver.decode(d,up,json.writeValueAsBytes(state.put("sn","SN2"))));
        for (var action : List.of(HuaxiaAction.FLEET_ON, HuaxiaAction.FLEET_OFF)) {
            var packet = QianyiCommands.encode(json,d,action,id,Instant.now(),0,null,null);
            var command = json.readTree(packet.payload());
            assertEquals("barrierKeepOpen",command.path("cmd").asText());
            assertEquals(action == HuaxiaAction.FLEET_ON ? 1 : 0,command.path("isKeepOpen").intValue());
            assertEquals(id,command.path("msg_id").asText());
            var response = json.createObjectNode().put("cmd","barrierKeepOpen_rsp").put("sn","SN1")
                    .put("msg_id",id).put("status","ok");
            assertEquals(EventType.COMMAND_REPLY,driver.decode(d,up,json.writeValueAsBytes(response)).getFirst().eventType());
        }
        var open = QianyiCommands.encode(json,d,HuaxiaAction.OPEN,id,Instant.now(),0,null,null);
        assertEquals("/Product1/SN1/user/get",open.topic());
        var body = json.readTree(open.payload());
        assertEquals("iooutput",body.path("cmd").asText());
        assertEquals(1,body.path("ionum").asInt());
        assertEquals("on",body.path("action").asText());
        assertEquals(id,body.path("msg_id").asText());
        assertTrue(body.path("utc_ts").isIntegralNumber());
        var ack = json.createObjectNode().put("cmd","iooutput_rsp").put("msg_id",id).put("type","on").put("status","ok");
        assertEquals(EventType.COMMAND_REPLY,driver.decode(d,up,json.writeValueAsBytes(ack)).getFirst().eventType());
    }

    @Test void switchBetweenAllThreeRoutes() throws Exception {
        var store = mock(DeviceStore.class);
        var inbox = new DeviceInbox(store,new DriverRegistry(List.of(driver)),null,mock(ApplicationEventPublisher.class),
                new MessageRedactor(json),json);
        var previous = device;
        for (var route : List.of(
                List.of("/Product1/SN1/user/update","/Product1/SN1/user/get","Product1"),
                List.of("/SN1/user/update","/SN1/user/get",""),
                List.of("aiot/plate/SN1","device/plate/SN1",""))) {
            String up=route.get(0), down=route.get(1);
            when(store.bySerial("SN1")).thenReturn(java.util.Optional.of(previous));
            var root=json.createObjectNode().put("cmd","camera_register").put("msg_id",id).put("sn","SN1")
                    .put("pubtopic",up).put("subtopic",down).put("product_key",route.get(2));
            var ack=inbox.receive("/serverAll",0,json.writeValueAsBytes(root));
            assertEquals(down,ack.topic());
            assertEquals("camera_register_rsp",json.readTree(ack.payload()).path("cmd").asText());
            var heart=message("mqtt_herat","SN1");
            when(store.inbound(any(),eq(up),eq(0),anyString(),anyString(),eq("PROCESSED"))).thenReturn(true);
            assertNull(inbox.receive(up,0,heart));
            var event=driver.decode(previous,up,heart).getFirst();
            String key=event.data().path("qyProduct").textValue();
            verify(store).seen(argThat(e -> e.eventType()==EventType.HEARTBEAT && key.equals(e.data().path("qyProduct").textValue())));
            var current=new DeviceContext(1,1,1,1,"SN1","QY","","4.23","","ENTRY",true,true,false,"NONE",key);
            assertEquals(down,QianyiCommands.encode(json,current,HuaxiaAction.VERSION,id,Instant.now(),0,null,null).topic());
            var result=root.put("cmd","result").put("type","online").put("utc_ts",Instant.now().getEpochSecond()).put("plate_num","粤A12345");
            assertEquals(down,driver.response(driver.decode(current,up,json.writeValueAsBytes(result)).getFirst()).topic());
            if (up.equals("/SN1/user/update")) {
                var state=json.createObjectNode().put("cmd","barrieState_rsp").put("msg_id",id).put("open_state",0).put("close_state",1);
                assertEquals(EventType.COMMAND_REPLY,driver.decode(current,up,json.writeValueAsBytes(state)).getFirst().eventType());
                assertThrows(ProtocolException.class,()->driver.decode(current,"/Product1/SN1/user/update",json.writeValueAsBytes(state)));
                assertThrows(ProtocolException.class,()->driver.decode(current,"/SN2/user/update",heart));
                assertThrows(ProtocolException.class,()->driver.decode(current,"/serverAll",json.writeValueAsBytes(
                        root.put("cmd","camera_register").put("subtopic","/SN2/user/get"))));
            }
            previous=current;
        }
    }

    @Test void registration() throws Exception {
        var packet = message("camera_register","SN1");
        assertEquals("SN1",QianyiDriver.registrationSerial(packet));
        var response = driver.response(driver.decode(device,"/serverAll",packet).get(0));
        assertEquals("device/plate/SN1",response.topic());
        assertEquals("camera_register_rsp",json.readTree(response.payload()).path("cmd").asText());
        assertThrows(ProtocolException.class,()->driver.decode(device,topic,packet));
        var bad = (com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(packet);
        bad.put("subtopic","device/plate/SN2");
        assertThrows(ProtocolException.class,()->driver.decode(device,"/serverAll",json.writeValueAsBytes(bad)));
    }

    @Test void presenceAndIdentity() throws Exception {
        var heart = driver.decode(device,topic,message("mqtt_herat","SN1")).get(0);
        assertEquals(EventType.HEARTBEAT,heart.eventType());
        assertNull(driver.response(heart));
        assertEquals(EventType.DEVICE_OFFLINE,driver.decode(device,topic,message("offline","SN1")).get(0).eventType());
        assertThrows(ProtocolException.class,()->driver.decode(device,topic,message("mqtt_herat","SN2")));
        assertThrows(ProtocolException.class,()->driver.encode(device,null));
        assertFalse(device.liveGate());
    }

    @Test void laneOverridesBothCameraDirections() throws Exception {
        for (String direction : List.of("ENTRY","EXIT")) {
            var lane = new DeviceContext(1,1,1,1,"SN1","QY","","4.23","",direction,true,true,true,"FK");
            var node = json.createObjectNode().put("cmd","result").put("sn","SN1").put("msg_id",id)
                    .put("type","online").put("utc_ts",Instant.now().getEpochSecond()).put("plate_num","粤BD12345")
                    .put("trigger_type","video").put("inout","ENTRY".equals(direction)?"out":"in");
            var event = driver.decode(lane,topic,json.writeValueAsBytes(node)).getFirst();
            assertFalse(event.observationOnly());
            assertEquals(direction,event.device().direction());
            node.put("trigger_type","swtrigger");
            assertTrue(driver.decode(lane,topic,json.writeValueAsBytes(node)).getFirst().observationOnly());
            node.put("plate_num","无牌车").put("plate_val",true).put("AeType",0);
            var scan = driver.decode(lane,topic,json.writeValueAsBytes(node)).getFirst();
            assertTrue(scan.observationOnly());
            assertTrue(scan.data().path("scanEligible").asBoolean());
            node.put("type","offline");
            assertFalse(driver.decode(lane,topic,json.writeValueAsBytes(node)).getFirst().data().has("scanEligible"));
        }
    }

    @Test void exitDisplayNeverAuthorizesRelease() throws Exception {
        var exit = new DeviceContext(1,1,1,1,"SN1","QY","","4.23","","EXIT",true,true,false,"FK");
        var node = json.createObjectNode().put("cmd","result").put("sn","SN1").put("msg_id",id)
                .put("type","online").put("utc_ts",Instant.now().getEpochSecond()).put("plate_num","粤BD12345")
                .put("trigger_type","video");
        for (String direction : List.of("in","out")) {
            var event = driver.decode(exit,topic,json.writeValueAsBytes(node.put("inout",direction).put("plate_color","绿色"))).getFirst();
            assertTrue(event.observationOnly());
            assertTrue(event.data().path("exitPlatePrompt").asBoolean());
            assertEquals("绿色",event.data().path("plateColor").asText());
        }
        node.put("trigger_type","swtrigger");
        assertFalse(driver.decode(exit,topic,json.writeValueAsBytes(node)).getFirst().data().has("exitPlatePrompt"));
        node.put("trigger_type","video").put("utc_ts",Instant.now().minusSeconds(60).getEpochSecond());
        assertFalse(driver.decode(exit,topic,json.writeValueAsBytes(node)).getFirst().data().has("exitPlatePrompt"));
    }

    @Test void result() throws Exception {
        var node = json.createObjectNode().put("cmd","result").put("msg_id",id).put("plate_num","粤BD12345")
                .put("type","online").put("utc_ts",Instant.now().getEpochSecond()).put("trigger_type","video")
                .put("full_pic","abcd").put("plate_pic","efgh");
        byte[] packet = json.writeValueAsBytes(node);
        var event = driver.decode(device,topic,packet).get(0);
        assertEquals("粤BD12345",event.plateNo());
        assertTrue(event.observationOnly());
        assertFalse(event.historical());
        assertEquals("abcd",event.data().path("fullPic").asText());
        assertFalse(new MessageRedactor(json).clean(packet).contains("efgh"));
        var reply = json.readTree(driver.response(event).payload());
        assertEquals("result_rsp",reply.path("cmd").asText());
        assertEquals("ok",reply.path("status").asText());
        assertEquals(id,reply.path("msg_id").asText());
        for (String shortId : List.of("179808747778","17980874777")) {
            node.put("msg_id",shortId).put("sn","SN1");
            var shortEvent = driver.decode(device,topic,json.writeValueAsBytes(node)).getFirst();
            assertEquals(shortId,json.readTree(driver.response(shortEvent).payload()).path("msg_id").asText());
        }
        node.put("msg_id",id);
        node.put("type","offline").put("plate_num","null");
        var history = driver.decode(device,topic,json.writeValueAsBytes(node)).get(0);
        assertTrue(history.historical());
        assertNull(history.plateNo());
        node.put("type","online").put("utc_ts",1646717165);
        assertTrue(driver.decode(device,topic,json.writeValueAsBytes(node)).get(0).historical());
        node.put("plate_encryption_state",1);
        assertThrows(ProtocolException.class,()->driver.decode(device,topic,json.writeValueAsBytes(node)));
    }
}
