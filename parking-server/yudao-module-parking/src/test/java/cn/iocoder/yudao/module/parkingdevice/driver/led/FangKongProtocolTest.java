package cn.iocoder.yudao.module.parkingdevice.driver.led;

import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.LedFrame;
import cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiCommands;
import cn.iocoder.yudao.module.parkingdevice.driver.vz.VzCommands;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.Charset;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FangKongProtocolTest {
    private static final HexFormat HEX=HexFormat.of();
    private static final Charset GBK=Charset.forName("GBK");
    private static final List<S100Protocol.Line> LINES=List.of(
        new S100Protocol.Line("临时车",0x00ff00,0),new S100Protocol.Line("粤A12345",0xffff00,0),
        new S100Protocol.Line("请缴费10.50元",0xffff00,0),new S100Protocol.Line("一路平安",0xff0000,0));

    @Test void feeReplayIncludesMinutes() {
        assertArrayEquals(("粤A12345"+(char)46+"1"+(char)47+"1分"+(char)11+"12元").getBytes(GBK),
                FangKongProtocol.voice("粤A12345,停车1小时1分,请缴费12元"));
        assertArrayEquals(((char)46+"1"+(char)47).getBytes(GBK),FangKongProtocol.voice("停车1小时"));
    }
    @Test void customVoice() {
        assertArrayEquals(HEX.parseHex("7F0D7F0B"),FangKongProtocol.voice("业主车,贵宾车"));
        String speech="粤A12345,业主车,欢迎回家";
        byte[] bytes=speech.getBytes(GBK);
        assertEquals(FangKongProtocol.display(100,10,LINES,"")+"FD00"+
                HexFormat.of().withUpperCase().toHexDigits((byte)(bytes.length+2))+"0101"+
                HexFormat.of().withUpperCase().formatHex(bytes),FangKongProtocol.display(100,10,LINES,speech));
    }
    @Test void vendorCrcVector() {
        assertEquals(0xe560,FangKongProtocol.crc(HEX.parseHex("01640011000B01B5DAD2BBD0D0B9E3B8E60000")));
    }
    @Test void screenVoiceAndQr() {
        String silent=FangKongProtocol.display(100,10,LINES,"");
        assertTrue(silent.startsWith("AA550064002900"));
        assertEquals(HEX.parseHex(silent).length,11+Integer.parseInt(silent.substring(14,16),16));
        assertTrue(silent.substring(16).startsWith("0A0206"));
        String withVoice=FangKongProtocol.display(100,10,LINES,"临时车,粤A12345,请缴费10.50元,一路平安");
        assertTrue(withVoice.startsWith(silent+"AA550064002200"));
        assertArrayEquals(("!粤A12345"+(char)11+"10点50元"+(char)2).getBytes(GBK),
                FangKongProtocol.voice("临时车,粤A12345,请缴费10.50元,一路平安"));
        assertArrayEquals(HEX.parseHex("223D3330CCEC01"),FangKongProtocol.voice("月租车,剩余30天,欢迎光临"));
        assertTrue(FangKongProtocol.laneQr(100,"https://test").startsWith("AA5500640028000F020001"));
        assertThrows(IllegalArgumentException.class,()->FangKongProtocol.laneQr(100,"a".repeat(181)));
    }
    @Test void transparentTransport() throws Exception {
        var json=new ObjectMapper();
        var now=Instant.now();
        var frame=FangKongProtocol.display(100,10,LINES,"欢迎光临");
        var qy=new DeviceContext(1,1,1,1,"SN","QY","","4.23","","ENTRY",true,true,true,"FK","Key1");
        var vz=new DeviceContext(1,1,1,1,"SN","VZ","","1.0","","ENTRY",true,true,true,"FK");
        var a=QianyiCommands.encode(json,qy,HuaxiaAction.LED,"id",now,2,frame,null);
        assertEquals(frame,json.readTree(a.payload()).at("/rs485ch2_data/0/data").asText());
        var b=VzCommands.encode(json,vz,HuaxiaAction.LED,"id",now,1,frame,null,null);
        assertArrayEquals(HEX.parseHex(frame),Base64.getDecoder().decode(json.readTree(b.payload()).at("/payload/body/serialData/0/data").asText()));
        var c=LedFrame.transmit(json,"SN","id",now,1,frame);
        assertEquals(frame,json.readTree(c.payload()).at("/chn1Data/0/data").asText());
    }
}
