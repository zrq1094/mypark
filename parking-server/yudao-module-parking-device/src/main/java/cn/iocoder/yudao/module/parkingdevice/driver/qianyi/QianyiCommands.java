package cn.iocoder.yudao.module.parkingdevice.driver.qianyi;

import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

public final class QianyiCommands {
    private QianyiCommands() {}

    public static String name(HuaxiaAction action) {
        return switch (action) {
            case OPEN, CLOSE -> "iooutput";
            case FLEET_ON, FLEET_OFF -> "barrierKeepOpen";
            case VERSION -> "barrieState";
            case TRIGGER -> "sftrigger";
            case LED -> "rs485";
            case LIST_ADD -> "listadd";
            case LIST_DELETE -> "listdelete";
            case LIST_CLEAR -> "listdeleteall";
            default -> null;
        };
    }

    public static EncodedCommand encode(ObjectMapper json, DeviceContext d, HuaxiaAction action, String id,
                                        Instant now, int channel, String frame, List<HuaxiaAction.Plate> plates) {
        String cmd = name(action);
        if (cmd == null || !"QY".equals(d.brand()) || !d.supportedCamera())
            throw new IllegalArgumentException("Unsupported camera command");
        var root = json.createObjectNode().put("cmd",cmd).put("msg_id",id);
        switch (action) {
            case OPEN, CLOSE -> root.put("ionum",1).put("action",action.opens() ? "on" : "off")
                    .put("utc_ts",now.getEpochSecond());
            case FLEET_ON, FLEET_OFF -> root.put("isKeepOpen", action == HuaxiaAction.FLEET_ON ? 1 : 0);
            case TRIGGER -> root.put("utc_ts",now.getEpochSecond());
            case LED -> {
                if (!d.hasDisplayBoard() || channel < 1 || channel > 2 || frame == null || !frame.matches("[a-fA-F0-9]+")
                        || frame.length()%2 != 0) throw new IllegalArgumentException("Invalid serial data");
                root.put("encode_type","hex2string").putArray("rs485ch"+channel+"_data").addObject().put("data",frame);
            }
            case LIST_CLEAR, LIST_ADD, LIST_DELETE -> {
                if (plates == null || plates.size()>10 || plates.isEmpty() != (action == HuaxiaAction.LIST_CLEAR))
                    throw new IllegalArgumentException("Invalid list size");
                if (action == HuaxiaAction.LIST_CLEAR) break;
                if (action == HuaxiaAction.LIST_DELETE) root.put("type","W");
                var rows = root.putArray("list_data");
                for (var p : plates) {
                    if (p.plateNum()==null || p.plateNum().isBlank() || p.plateNum().length()>15)
                        throw new IllegalArgumentException("Invalid plate");
                    var row = rows.addObject().put("platenum",p.plateNum());
                    if (action == HuaxiaAction.LIST_ADD)
                        row.put("type","W").put("start",p.startTime()).put("end",p.endTime());
                }
            }
            default -> { }
        }
        return new EncodedCommand(QianyiTopics.down(d.deviceSn(),d.qyProduct()),root.toString().getBytes(StandardCharsets.UTF_8));
    }
}
