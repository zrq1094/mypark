package cn.iocoder.yudao.module.parkingdevice.driver.led;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class S100QrTest {
    @Test void brightnessAndVolume() {
        assertEquals("0064FFFF0C01327762",S100Protocol.brightness(0,50));
        assertEquals("0064FFFF0D02320A53DD",S100Protocol.volume(0,50,10,null,0,0,0));
        assertEquals("0F64FFFF0D08320A01161E07000F2E20",S100Protocol.volume(15,50,10,true,1350,420,15));
        assertTrue(S100Protocol.volume(0,0,100,false,0,0,0).startsWith("0064FFFF0D080064000000000000"));
        assertThrows(IllegalArgumentException.class,()->S100Protocol.brightness(0,9));
        assertThrows(IllegalArgumentException.class,()->S100Protocol.volume(0,101,0,null,0,0,0));
        assertThrows(IllegalArgumentException.class,()->S100Protocol.volume(0,10,20,true,1440,0,5));
        var ack = new ObjectMapper().createObjectNode();
        S100Protocol.readAck("0064FFFF0C0100F6B7",ack);
        assertEquals(12,ack.get("ledCommand").asInt());
        S100Protocol.readAck("0064FFFF0D0100A777",ack);
        assertEquals(13,ack.get("ledCommand").asInt());
        assertEquals(0,ack.get("ledAck").asInt());
    }

    @Test void vacancyFrames() {
        assertEquals("0064FFFFE30901000005000A000000A045", S100Protocol.vacancy(0,true,5,10));
        assertTrue(S100Protocol.vacancy(255,true,0,100000).startsWith("FF64FFFFE3090100000000A0860100"));
        assertTrue(S100Protocol.vacancy(1,false,0,0).startsWith("0164FFFFE309000000000000000000"));
        assertThrows(IllegalArgumentException.class,()->S100Protocol.vacancy(0,true,0,-1));
        var ack = new ObjectMapper().createObjectNode();
        S100Protocol.readAck("0064FFFFE30100C742",ack);
        assertEquals(227,ack.get("ledCommand").asInt());
        assertEquals(0,ack.get("ledAck").asInt());
    }

    @Test void vendorFrames() {
        String url = "http://www.baidu.com";
        assertEquals("0064FFFFE74500000000000000000014150D687474703A2F2F7777772E62616964752E636F6D00BBB6D3ADB9E2C1D90ACEDEC5C6B3B5C7EBC9A8C2EB00CEDEC5C6B3B52CC7EBC9A8C2EB00356A", S100Protocol.qrPage(0,true,url,"欢迎光临\n无牌车请扫码","无牌车,请扫码"));
        assertEquals("0064FFFFE1580100000000FF0000000000000014228000000000000000000000000000000000687474703A2F2F7777772E62616964752E636F6D00D4C1423132333435362CCDA3B3B531D0A1CAB13330B7D62CC7EBBDBBB7D13130D4AA00204F", S100Protocol.qrPage(0,false,url,"粤B123456,停车1小时30分,请交费10元",""));
        var ack = new ObjectMapper().createObjectNode();
        S100Protocol.readAck("0064FFFFE101006682",ack);
        assertEquals(225,ack.path("ledCommand").asInt());
        assertEquals(0,ack.get("ledAck").asInt());
        assertThrows(IllegalArgumentException.class,()->S100Protocol.laneQr(0,false,"a".repeat(255)));
    }
}
