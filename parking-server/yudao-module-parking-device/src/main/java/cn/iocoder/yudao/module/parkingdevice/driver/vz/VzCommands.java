package cn.iocoder.yudao.module.parkingdevice.driver.vz;

import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class VzCommands {
    private VzCommands() {}

    public static String name(HuaxiaAction action) {
        return switch (action) {
            case OPEN, CLOSE -> "gpio_out";
            case TRIGGER -> "ivs_trigger";
            case LED -> "serial_data";
            case VERSION -> "get_device_timestamp";
            case LIST_ADD, LIST_DELETE, LIST_CLEAR -> "white_list_operator";
            default -> null;
        };
    }

    public static EncodedCommand encode(ObjectMapper json, DeviceContext device, HuaxiaAction action,
            String id, Instant now, int channel, String frame, List<HuaxiaAction.Plate> plates, ZoneId zone) {
        String name = name(action);
        if (name == null || !"VZ".equals(device.brand())) throw new IllegalArgumentException("Unsupported camera action");
        var root = json.createObjectNode().put("sn",device.deviceSn()).put("id",id).put("name",name)
                .put("version","1.0").put("timestamp",now.getEpochSecond());
        var body = root.putObject("payload").put("type",name).putObject("body");
        switch (action) {
            case OPEN, CLOSE -> body.put("io", action == HuaxiaAction.OPEN ? 0 : 1).put("value",2).put("delay",500);
            case LED -> {
                if (!device.hasDisplayBoard() || channel < 1 || channel > 2 || frame == null || frame.isBlank())
                    throw new IllegalArgumentException("Invalid serial channel or frame");
                byte[] raw = HexFormat.of().parseHex(frame);
                body.put("interval",50).putArray("serialData").addObject().put("serialChannel",channel-1)
                        .put("data",Base64.getEncoder().encodeToString(raw)).put("dataLen",raw.length);
            }
            case LIST_ADD, LIST_DELETE, LIST_CLEAR -> {
                boolean add = action == HuaxiaAction.LIST_ADD;
                if (plates == null || plates.size() > 100 || plates.isEmpty() != (action == HuaxiaAction.LIST_CLEAR)
                        || plates.stream().anyMatch(p -> p.plateNum() == null || p.plateNum().isBlank()))
                    throw new IllegalArgumentException("Invalid camera list");
                body.put("operator_type",add ? "update_or_add" : "delete");
                if (add) {
                    String created = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone).format(now);
                    var rows = body.putArray("dldb_rec");
                    for (var p : plates) rows.addObject().put("plate",p.plateNum()).put("create_time",created)
                            .put("enable_time",p.startTime().replace('/','-')).put("overdue_time",p.endTime().replace('/','-'))
                            .put("enable",1).put("time_seg_enable",0).put("need_alarm",0);
                } else if (action == HuaxiaAction.LIST_DELETE) {
                    var keys = body.putArray("plate");
                    plates.forEach(p -> keys.add(p.plateNum()));
                }
                // Only an explicitly confirmed LIST_CLEAR may omit plate.
            }
            default -> { }
        }
        return new EncodedCommand("device/"+device.deviceSn()+"/message/down/"+name,
                root.toString().getBytes(StandardCharsets.UTF_8));
    }

    public static EncodedCommand open(ObjectMapper json, DeviceContext device, String id, Instant now) {
        if ("QY".equals(device.brand())) return cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiCommands
                .encode(json,device,HuaxiaAction.OPEN,id,now,0,null,null);
        return "VZ".equals(device.brand()) ? encode(json,device,HuaxiaAction.OPEN,id,now,0,null,null,null)
                : HuaxiaAction.OPEN.encode(json,device.deviceSn(),id,now);
    }
}
