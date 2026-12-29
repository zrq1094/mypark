package cn.iocoder.yudao.module.parkingdevice.huaxia;

import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaDriver;
import cn.iocoder.yudao.module.parkingdevice.driver.led.S100Protocol;
import cn.iocoder.yudao.module.parkingdevice.driver.led.S100Protocol.Line;
import cn.iocoder.yudao.module.parkingdevice.handler.MessageRedactor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import cn.iocoder.yudao.module.parkingdevice.handler.DeviceInbox;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.core.registry.DriverRegistry;
import org.springframework.context.ApplicationEventPublisher;
import java.util.List;
import java.util.Optional;
import static org.mockito.Mockito.*;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class HuaxiaDriverTest {
    @Test void captureIsNotRecognition() throws Exception {
        var root = mapper.createObjectNode().put("cmd","capReport").put("devId","HX001")
                .put("msgId","1562566751001402b681").put("whichMsg","1562566753001402b999")
                .put("utcTs",Instant.now().getEpochSecond()).put("picPath","/picture/capture.jpg");
        var e = driver.decode(device,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst();
        assertEquals(EventType.IMAGE_UPLOAD,e.eventType());
        assertEquals("/picture/capture.jpg",e.data().path("picPath").asText());
        assertTrue(e.observationOnly());
        root.remove("whichMsg");
        assertThrows(ProtocolException.class,()->driver.decode(device,"/device/HX001/update",mapper.writeValueAsBytes(root)));
    }

    @Test void ledManufacturerVectorAndAck() throws Exception {
        var lines = List.of(new Line("第一行",0xFF0000,21),new Line("第二行",0x00FF00,1),
                new Line("第三行",0xFF0000,1),new Line("欢迎光临",0x00FF00,1));
        assertEquals("0064FFFF6F5C00000400150105000300FF00000006B5DAD2BBD0D0"
                + "0D0101010500030000FF000006B5DAB6FED0D00D02010105000300FF00000006B5DAC8FDD0D00D"
                + "0301010500030000FF000008BBB6D3ADB9E2C1D9000A08BBB6D3ADB9E2C1D9000634",
                S100Protocol.display(0,0,lines,"欢迎光临"));
        assertThrows(IllegalArgumentException.class,()->S100Protocol.display(0,10,lines,"车".repeat(100)));
        root.put("cmd","rs485DataPut");
        content.put("chnNum",1).put("dataType","hex2string").put("data","0064FFFF6F010006A9");
        assertFalse(driver.decode(device,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst().data().has("ledAck"));
        var s100 = new DeviceContext(1,1,1,1,"HX001","HX","","1.21","","ENTRY",true,true,false,"S100");
        var ack = driver.decode(s100,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst();
        assertEquals(0,ack.data().path("ledAck").asInt(-1));
        content.put("data","0064FFFF6F010006AA");
        assertFalse(driver.decode(s100,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst().data().has("ledAck"));
        root.put("cmd","rs485TransmitRsp").put("status","ok").remove("devId");
        assertEquals(EventType.COMMAND_REPLY,driver.decode(device,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst().eventType());
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final HuaxiaDriver driver = new HuaxiaDriver(mapper,
            mock(cn.iocoder.yudao.module.parkingdevice.driver.huaxia.CameraSecrets.class));
    private final DeviceContext device = new DeviceContext(1, 1, 1, 1, "HX001", "HX", "", "1.21", "", "ENTRY", true, false);
    private final long now = Instant.now().getEpochSecond();
    private final ObjectNode root = mapper.createObjectNode().put("devId", "HX001").put("msgId", "1562566751001402b681")
            .put("utcTs", now).put("cmd", "plateResult");
    private final ObjectNode content = root.putObject("content").put("inOut", "in")
            .put("triggerTime", now).put("plateNum", "湘 A12345");

    private DeviceEvent decode() throws Exception {
        return driver.decode(device, "/device/HX001/update", mapper.writeValueAsBytes(root)).getFirst();
    }

    private final DeviceStore store = mock(DeviceStore.class);
    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private final DeviceInbox inbox = new DeviceInbox(store, new DriverRegistry(List.of(driver)), null,
            publisher, new MessageRedactor(mapper), mapper);

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void acceptNativeHeartbeatAndRecognition(int qos) throws Exception {
        String topic = "/device/HX001/update";
        when(store.bySerial("HX001")).thenReturn(Optional.of(device));
        when(store.inbound(any(), eq(topic), eq(qos), anyString(), anyString(), eq("PROCESSED"))).thenReturn(true);
        assertNull(inbox.receive(topic, qos, mapper.writeValueAsBytes(root)));
        root.put("cmd", "heartbeat").put("msgId", "1562566751001402b682");
        var reply = inbox.receive(topic, qos, mapper.writeValueAsBytes(root));
        assertEquals("/device/HX001/get", reply.topic());
        verify(store).recognition(device, "1562566751001402b681", "湘A12345", "RECOGNIZED", false, Instant.ofEpochSecond(now));
        verify(store).presence(device, true, "HEARTBEAT");
        verify(store).presence(device, true, "PLATE_RECOGNITION");
        verify(store, times(2)).seen(any());
    }

    @Test void failedVerificationArchivedWithoutAcceptingPlate() throws Exception {
        when(store.bySerial("HX001")).thenReturn(Optional.of(device));
        content.put("encrypt_verify", false);
        inbox.receive("/device/HX001/update", 0, mapper.writeValueAsBytes(root));
        verify(store).recognition(device, "1562566751001402b681", null, "VERIFY_FAILED", false, Instant.ofEpochSecond(now));
        verify(store, never()).seen(any());
        verifyNoInteractions(publisher);
    }

    @Test void rejectWrongTopicBrandOrQos() throws Exception {
        byte[] bytes = mapper.writeValueAsBytes(root.put("cmd", "heartbeat"));
        inbox.receive("parking/HX001/up/heartbeat", 0, bytes);
        inbox.receive("/device/HX001/update", 2, bytes);
        verifyNoInteractions(store);
        var other = new DeviceContext(1, 1, 1, 1, "HX001", "SIMULATOR", "", "1.0", "", "ENTRY", true, false);
        when(store.bySerial("HX001")).thenReturn(Optional.of(other));
        inbox.receive("/device/HX001/update", 0, bytes);
        verify(store).bySerial("HX001");
        verifyNoMoreInteractions(store);
        verifyNoInteractions(publisher);
    }

    @Test void huaxiaDownlinksAndReplies() throws Exception {
        for (var action : cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction.values()) {
            var at = Instant.now();
            var id = cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction.nextId(at);
            if (action.name().equals("LED")) {
                assertThrows(IllegalArgumentException.class, () -> action.encode(mapper,device.deviceSn(),id,at));
                continue;
            }
            var encoded = action.listCommand()
                    ? action.encodeList(mapper,device.deviceSn(),id,at,action.name().equals("LIST_CLEAR") ? java.util.List.of()
                      : java.util.List.of(new cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction.Plate(
                        "苏A12345","2026/01/01 00:00:00","2027/01/01 00:00:00")))
                    : action.encode(mapper,device.deviceSn(),id,at);
            var body = mapper.readTree(encoded.payload());
            assertEquals("/device/HX001/get",encoded.topic());
            assertTrue(id.matches("[0-9]{13}[a-z0-9]{7}"));
            assertEquals(at.getEpochSecond(),body.path("utcTs").asLong());
            assertEquals(id,body.path("msgId").asText());
            String cmd = body.path("cmd").asText();
            switch (action) {
                case OPEN, CLOSE -> {
                    assertEquals("ioOutput",cmd);
                    assertEquals("on",body.at("/gpioData/action").asText());
                    assertEquals(action.opens() ? "io1" : "io2",body.at("/gpioData/ioNum").asText());
                }
                case FLEET_ON, FLEET_OFF -> {
                    assertEquals("motorCade",cmd);
                    assertEquals(action.opens() ? "on" : "off",body.path("action").asText());
                }
                case TRIGGER -> assertEquals("sfTrigger",cmd);
                case VERSION -> assertEquals("getVerInfo",cmd);
                case FLEET_STATUS -> assertEquals("getMotorCadeStatus",cmd);
            }
            var response = mapper.createObjectNode().put("cmd",cmd+"Rsp").put("status","ok")
                    .put("msgId",id).put("utcTs",now).put("appVer","20261101").put("mqttVer","1.21").put("action","off");
            var event = driver.decode(device,"/device/HX001/update",mapper.writeValueAsBytes(response)).getFirst();
            assertEquals(EventType.COMMAND_REPLY,event.eventType());
            assertEquals(id,event.eventId());
            if (action.name().equals("VERSION")) assertTrue(action.feedback(event.data()).contains("20261101"));
            if (action.name().equals("FLEET_STATUS")) assertEquals("车队模式已关闭",action.feedback(event.data()));
            response.put("devId","HX002");
            assertThrows(ProtocolException.class, () -> driver.decode(device,"/device/HX001/update",mapper.writeValueAsBytes(response)));
        }
    }

    @Test void heartbeat() throws Exception {
        root.put("cmd", "heartbeat");
        var event = decode();
        assertEquals(EventType.HEARTBEAT, event.eventType());
        var reply = driver.response(event);
        assertEquals("/device/HX001/get", reply.topic());
        var body = mapper.readTree(reply.payload());
        assertEquals("heartbeatRsp", body.path("cmd").asText());
        assertEquals(event.eventId(), body.path("msgId").asText());
        assertEquals("ok", body.path("status").asText());
    }

    @Test void observationOnly() throws Exception {
        var event = decode();
        assertTrue(event.observationOnly());
        assertEquals("湘A12345", event.plateNo());
        assertFalse(event.historical());
        assertNull(driver.response(event));
        assertThrows(ProtocolException.class, () -> driver.encode(device, null));
        content.put("plateNum", "无牌车").put("type","online").put("triggerType","video");
        assertTrue(decode().data().path("scanEligible").asBoolean());
        assertTrue(decode().observationOnly());
        content.put("triggerType","soft");
        assertFalse(decode().data().has("scanEligible"));
        assertNull(decode().plateNo());
    }

    @Test void softNoPlateOffersScanOnlyForFreshOnlineResult() throws Exception {
        var camera = new DeviceContext(1,1,1,1,"HX001","HX","","1.21","","ENTRY",true,true,true,"S100");
        content.put("plateNum","无牌车").put("type","online").put("triggerType","swtrigger");
        var result = driver.decode(camera,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst();
        assertTrue(result.data().path("scanEligible").asBoolean());
        assertTrue(result.observationOnly());
        assertNull(result.plateNo());
        content.put("type","offline");
        assertFalse(decode().data().has("scanEligible"));
        content.put("type","online").put("triggerTime",now-60);
        assertFalse(decode().data().has("scanEligible"));
    }

    @Test void historical() throws Exception {
        content.put("type", "offline");
        assertTrue(decode().historical());
        content.put("type", "online").put("triggerTime", now - 60);
        assertTrue(decode().historical());
    }

    private void challenge() {
        root.put("cmd", "encryptVerify").put("version", "1.0").put("tmpStr", "challenge").put("camTime", 1700000000)
                .put("msgId", System.currentTimeMillis() + "abc1234").remove("utcTs");
    }

    @Test void verificationReplyIsScopedAndRedacted() throws Exception {
        challenge();
        when(store.bySerial("HX001")).thenReturn(Optional.of(device));
        var db = org.springframework.jdbc.core.simple.JdbcClient.create(
                new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:h2:mem:hxVerify;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_device(id INT, tenant_id INT, project_id INT, code VARCHAR, brand VARCHAR, enabled INT, deleted INT, camera_secret VARBINARY(640))").update();
        var secrets = new cn.iocoder.yudao.module.parkingdevice.driver.huaxia.CameraSecrets(db, "test-master");
        var original = secrets.seal(1, 2, "HX001", "mock-only");
        var renamed = secrets.rebind(original, 1, 2, "HX001", 3, "HX002");
        var restored = secrets.rebind(renamed, 1, 3, "HX002", 2, "HX001");
        var sealed = secrets.move(restored, 1, 2, 1, "HX001");
        assertThrows(IllegalStateException.class, () -> secrets.move(original, 1, 3, 1, "HX001"));
        assertFalse(java.util.Arrays.equals(sealed, secrets.seal(1, 1, "HX001", "mock-only")));
        db.sql("INSERT INTO park_device VALUES(1,1,1,'HX001','HX',1,0,?)").param(sealed).update();
        var inbox = new DeviceInbox(store, new DriverRegistry(List.of(new HuaxiaDriver(mapper, secrets))),
                null, publisher, new MessageRedactor(mapper), mapper);
        when(store.inbound(any(), anyString(), eq(0), anyString(), isNull(), eq("REPLY_READY"))).thenReturn(true, false);
        byte[] bytes = mapper.writeValueAsBytes(root);
        var reply = inbox.receive("/device/HX001/update", 0, bytes);
        assertEquals("/device/HX001/get", reply.topic());
        var answer = mapper.readTree(reply.payload());
        assertEquals("encryptVerifyRsp", answer.path("cmd").asText());
        assertEquals(root.get("msgId"), answer.get("msgId"));
        assertEquals("ok", answer.path("status").asText());
        assertEquals(4, answer.size());
        assertEquals("282474C995F3DA9BD81DAA0DC8907F8A", answer.path("signStr").asText());
        assertFalse(new MessageRedactor(mapper).clean(reply.payload()).contains("mock-only"));
        assertNull(inbox.receive("/device/HX001/update", 0, bytes));
        verifyNoInteractions(publisher);
        verify(store, never()).seen(any());
        root.put("action","modify");
        assertThrows(ProtocolException.class, this::decode);
        root.put("action","conn").put("msgId","1562566751001402b681");
        assertThrows(ProtocolException.class, this::decode);
    }

    @Test void verificationIsNotAHeartbeat() throws Exception {
        challenge();
        when(store.bySerial("HX001")).thenReturn(Optional.of(device));
        String topic = "/device/HX001/update";
        assertNull(inbox.receive(topic, 0, mapper.writeValueAsBytes(root)));
        verify(store).message(eq(device), isNull(), eq("UP"), eq("INVALID"), eq(topic), eq(0),
                isNull(), anyString(), isNull(), eq("VERIFY_REQUIRED"));
        verify(store, never()).seen(any());
        verifyNoInteractions(publisher);
    }

    @Test void commissionedCameraUsesLaneDirectionOnlyForLiveVideo() throws Exception {
        var gate = new DeviceContext(1,1,1,1,"HX001","HX","","1.21","","ENTRY",true,true,true);
        content.put("inOut","out").put("type","online").put("triggerType","video");
        var event = driver.decode(gate,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst();
        assertFalse(event.observationOnly());
        assertEquals("ENTRY",event.device().direction());
        assertEquals("out",event.data().path("reportedDirection").asText());
        content.put("triggerType","soft");
        assertTrue(driver.decode(gate,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst().observationOnly());
        content.put("triggerType","video").put("type","offline");
        assertTrue(driver.decode(gate,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst().observationOnly());
    }

    @Test void uncommissionedCameraAllowsDisplayForFreshVideoOnly() throws Exception {
        content.put("type", "online").put("triggerType", "video");
        var event = decode();
        assertTrue(event.observationOnly());
        assertTrue(event.data().path("plateDisplayEligible").asBoolean());

        content.put("triggerType", "swtrigger");
        assertFalse(decode().data().path("plateDisplayEligible").asBoolean());
        content.put("triggerType", "video").put("type", "offline");
        assertFalse(decode().data().path("plateDisplayEligible").asBoolean());
    }

    @Test void directionIsAdvisoryButAuthenticationIsRequired() throws Exception {
        content.put("inOut", "out");
        assertEquals("ENTRY",decode().device().direction());
        assertTrue(decode().observationOnly());
        content.put("inOut","in").put("type","online").put("triggerType","video");
        for (boolean commissioned : List.of(false,true)) {
            var exit = new DeviceContext(1,1,1,1,"HX001","HX","","1.21","","EXIT",true,true,commissioned,"S100");
            var e = driver.decode(exit,"/device/HX001/update",mapper.writeValueAsBytes(root)).getFirst();
            assertEquals("EXIT",e.device().direction());
            assertEquals("in",e.data().path("reportedDirection").asText());
            assertEquals(!commissioned,e.observationOnly());
        }
        content.put("inOut", "in").put("encrypt_verify", false);
        assertThrows(ProtocolException.class, this::decode);
        content.remove("encrypt_verify");
        root.put("devId", "other");
        assertThrows(ProtocolException.class, this::decode);
        root.put("devId", "HX001");
        assertThrows(ProtocolException.class, () -> driver.decode(device, "/device/other/update", mapper.writeValueAsBytes(root)));
    }

    @Test void redactPictures() {
        content.put("fullPic", "sensitive").put("platePic", "sensitive").put("encPlateNum", "sensitive");
        assertFalse(new MessageRedactor(mapper).clean(root).toString().contains("sensitive"));
    }
}
