package cn.iocoder.yudao.module.parkingdevice.driver.huaxia;

import cn.iocoder.yudao.module.parkingdevice.core.model.EncodedCommand;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/** Huaxia MQTT transport for a pre-encoded controller frame. */
public final class LedFrame {
    public static EncodedCommand transmit(ObjectMapper mapper, String serial, String id, Instant at, int channel, String frame) {
        if (channel!=1 && channel!=2) throw new IllegalArgumentException("Invalid RS485 channel");
        var body = mapper.createObjectNode().put("cmd","rs485Transmit").put("msgId",id)
                .put("utcTs",at.getEpochSecond()).put("encodeType","hex2string");
        body.putArray("chn"+channel+"Data").addObject().put("data",frame);
        return new EncodedCommand("/device/"+serial+"/get", body.toString().getBytes(StandardCharsets.UTF_8));
    }
}
