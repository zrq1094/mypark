package cn.iocoder.yudao.module.parkingdevice;

import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.driver.vz.VzDriver;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import cn.iocoder.yudao.module.parkingdevice.driver.vz.VzCommands;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import java.time.Instant;
import java.nio.charset.Charset;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;

class VzDriverTest {
    private final VzDriver driver = new VzDriver(new ObjectMapper());
    private final DeviceContext device = new DeviceContext(1,1,1,1,"SN-1","VZ","","1.0","","ENTRY",true,false);
    private final long now = Instant.now().getEpochSecond();
    private final String topic = "device/SN-1/message/up/ivs_result";

    private byte[] message(String license, long at) {
        return """
            {"id":"abc","sn":"SN-1","version":"1.0","name":"ivs_result","timestamp":%d,
             "payload":{"AlarmInfoPlate":{"serialno":"SN-1","result":{"PlateResult":{
             "license":"%s","isoffline":0,"full_image_content":"abcd","timeStamp":{"Timeval":{"sec":%d}}}}}}}
            """.formatted(now,license,at).getBytes();
    }

    @Test void recognition() {
        for (String encoding : new String[]{"GBK","UTF-8"}) {
            String plate = Base64.getEncoder().encodeToString("湘A12345".getBytes(Charset.forName(encoding)));
            var event = driver.decode(device,topic,message(plate,now)).getFirst();
            assertEquals("湘A12345",event.plateNo());
            assertEquals("abcd",event.data().path("fullPic").asText());
            assertTrue(event.observationOnly());
            assertFalse(event.historical());
            assertNull(driver.response(event));
        }
    }

    @Test void offlineAndInvalid() {
        assertTrue(driver.decode(device,topic+"_offline",message("",now)).getFirst().historical());
        assertTrue(driver.decode(device,topic,message("",now-60)).getFirst().historical());
        assertThrows(ProtocolException.class, () -> driver.decode(device,topic,message("!",now)));
        assertThrows(ProtocolException.class, () -> driver.decode(device,topic.replace("SN-1","other"),message("",now)));
        assertThrows(ProtocolException.class, () -> driver.decode(device,topic,
                new String(message("",now)).replace("SN-1","other").getBytes()));
    }

    private final DeviceContext live = new DeviceContext(1,1,1,1,"SN-1","VZ","","1.0","","ENTRY",true,true,true,"S100");

    @Test void sdkNoPlateOffersScanWithoutOpening() {
        var packet = new String(message("",now)).replace("\"isoffline\":0","\"isoffline\":0,\"triggerType\":4").getBytes();
        var scan = driver.decode(live,topic,packet).getFirst();
        assertTrue(scan.observationOnly());
        assertTrue(scan.data().path("scanEligible").asBoolean());
        assertFalse(driver.decode(live,topic+"_offline",packet).getFirst().data().has("scanEligible"));
    }

    @Test void liveRules() {
        String raw = new String(message("6LWjR1o3UzEz",now));
        var passage = raw.replace("\"isoffline\":0","\"isoffline\":0,\"triggerType\":67").getBytes();
        assertEquals(EventType.PASSAGE_CONFIRMED,driver.decode(live,topic,passage).getFirst().eventType());
        assertTrue(driver.decode(live,topic+"_offline",passage).getFirst().observationOnly());
        for (int trigger : new int[]{1,2,4,8,64}) {
            byte[] packet = raw.replace("\"isoffline\":0","\"isoffline\":0,\"triggerType\":"+trigger).getBytes();
            assertEquals(trigger != 1 && trigger != 8,driver.decode(live,topic,packet).getFirst().observationOnly());
            assertTrue(driver.decode(device,topic,packet).getFirst().observationOnly());
            assertTrue(driver.decode(live,topic+"_offline",packet).getFirst().observationOnly());
        }
    }

    @Test void commands() throws Exception {
        var json = new ObjectMapper();
        var instant = Instant.ofEpochSecond(now);
        var open = VzCommands.open(json,live,"abc",instant);
        assertEquals("device/SN-1/message/down/gpio_out",open.topic());
        assertEquals(2,json.readTree(open.payload()).at("/payload/body/value").intValue());
        var led = VzCommands.encode(json,live,HuaxiaAction.LED,"abc",instant,2,"FF01",null,null);
        var serial = json.readTree(led.payload()).at("/payload/body/serialData/0");
        assertEquals(1,serial.path("serialChannel").intValue());
        assertEquals(2,serial.path("dataLen").intValue());
        assertEquals("/wE=",serial.path("data").asText());
        var plates = java.util.List.of(new HuaxiaAction.Plate("湘A12345","2026/01/01 00:00:00","2027/01/01 00:00:00"));
        var add = VzCommands.encode(json,live,HuaxiaAction.LIST_ADD,"abc",instant,0,null,plates,java.time.ZoneOffset.UTC);
        var row = json.readTree(add.payload()).at("/payload/body/dldb_rec/0");
        assertEquals(0,row.path("need_alarm").asInt(-1));
        assertEquals("2027-01-01 00:00:00",row.path("overdue_time").asText());
        var del = VzCommands.encode(json,live,HuaxiaAction.LIST_DELETE,"abc",instant,0,null,plates,null);
        assertEquals("湘A12345",json.readTree(del.payload()).at("/payload/body/plate/0").asText());
        assertThrows(IllegalArgumentException.class, () -> VzCommands.encode(json,live,HuaxiaAction.LIST_DELETE,
                "abc",instant,0,null,java.util.List.of(),null));
        var clear = VzCommands.encode(json,live,HuaxiaAction.LIST_CLEAR,"abc",instant,0,null,java.util.List.of(),null);
        assertTrue(json.readTree(clear.payload()).at("/payload/body/plate").isMissingNode());
        var reply = json.readTree(open.payload()).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode)reply).put("code",200);
        var event = driver.decode(live,open.topic()+"/reply",json.writeValueAsBytes(reply)).getFirst();
        assertEquals(EventType.COMMAND_REPLY,event.eventType());
        assertEquals("ok",event.data().path("status").asText());
    }

    @Test void heartbeat() {
        var event = driver.decode(device,"$/device/SN-1/message/up/keep_alive", """
             {"id":"123","sn":"SN-1","version":"1.0","name":"keep_alive","timestamp":%d,
             "payload":{"body":{"timestamp":%d}}}
             """.formatted(now,now).getBytes()).getFirst();
        assertEquals(EventType.HEARTBEAT,event.eventType());
        assertNull(driver.response(event));
    }
}
