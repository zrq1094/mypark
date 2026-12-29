package cn.iocoder.yudao.module.parkingdevice.driver.led;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** 方控 4x4 横屏 / 小竖屏，20200725，未加密卡。 */
public final class FangKongProtocol {
    private static final Charset GBK = Charset.forName("GBK");
    private static final HexFormat HEX = HexFormat.of().withUpperCase();
    private static final Map<String,Integer> VOICE = Map.ofEntries(
            Map.entry("请等待",30), Map.entry("欢迎光临",1), Map.entry("一路平安",2), Map.entry("请等待人工放行",3),
            Map.entry("请联系管理员",3), Map.entry("请入场停车",20), Map.entry("临时车",33),
            Map.entry("月租车",34), Map.entry("免费车",36), Map.entry("禁止通行",43), Map.entry("一路顺风",95));

    private FangKongProtocol() {}

    // Attachment 2: exclude AA55/AF, include two zero password bytes, high byte first.
    static int crc(byte[] bytes) {
        int value = 0xffff;
        for (byte b : bytes) {
            value ^= b & 255;
            for (int i=0;i<8;i++) value = (value >>> 1) ^ ((value & 1)==0 ? 0 : 0xa001);
        }
        return value;
    }

    private static String frame(int address, int command, byte[] data) {
        if (address<0 || address>255 || data.length>244) throw new IllegalArgumentException("Invalid FK packet");
        byte[] body = new byte[data.length+8];
        body[1]=(byte)address;
        body[3]=(byte)command;
        body[5]=(byte)data.length;
        System.arraycopy(data,0,body,6,data.length);
        int checksum=crc(body);
        body[body.length-2]=(byte)(checksum >>> 8);
        body[body.length-1]=(byte)checksum;
        return "AA55"+HEX.formatHex(body)+"AF";
    }

    static byte[] voice(String speech) {
        var out = new ByteArrayOutputStream();
        for (String word : speech.split(",")) {
            Integer code=VOICE.get(word);
            if (code!=null) out.write(code);
            else if ("业主车".equals(word) || "贵宾车".equals(word)) {
                out.write(0x7F);
                out.write("业主车".equals(word) ? 0x0D : 0x0B);
            } else if ("请稍后".equals(word)) out.write(30);
            else if (word.matches("停车(?:[0-9]+小时)?(?:[0-9]+分)?") && word.length()>2) {
                out.write(46);
                String duration=word.substring(2);
                int hours=duration.indexOf("小时");
                if (hours>=0) {
                    out.writeBytes(duration.substring(0,hours).getBytes(GBK));
                    out.write(47);
                    duration=duration.substring(hours+2);
                }
                out.writeBytes(duration.getBytes(GBK));
            } else if (word.matches("请缴费[0-9]+([.][0-9]+)?元")) {
                out.write(11);
                out.writeBytes(word.substring(3).replace(".","点").getBytes(GBK));
            } else if (word.matches("剩余[0-9]+天")) {
                out.write(61);
                out.writeBytes(word.substring(2).getBytes(GBK));
            } else if (word.matches("[一-龥A-Z0-9-]+") && word.matches(".*[A-Z0-9].*")) {
                out.writeBytes(word.replace("-","").getBytes(GBK));
            } else if (!word.isBlank()) {
                return null; // No matching recorded phrase. Synthesize the complete sentence.
            }
        }
        if (out.size()>100) throw new IllegalArgumentException("FK voice too long");
        return out.toByteArray();
    }

    public static String display(int address, int seconds, List<S100Protocol.Line> lines, String speech) {
        if (seconds<1 || seconds>255 || lines.size()!=4) throw new IllegalArgumentException("Invalid FK display");
        var out=new ByteArrayOutputStream();
        for (var line : lines) {
            byte[] text=line.text().getBytes(GBK);
            if (text.length>60) throw new IllegalArgumentException("FK line too long");
            out.write(seconds);
            out.write(switch (line.rgb()) {
                case 0x00ff00 -> 2;
                case 0xffff00 -> 3;
                default -> 1;
            });
            out.write(text.length);
            out.writeBytes(text);
        }
        String display=frame(address,0x29,out.toByteArray());
        var sound=voice(speech);
        // A single transparent serial write keeps display and speech in order.
        String payload = display;
        if (sound == null) {
            // SYN6658 passthrough, two-byte length includes command and GBK selector.
            byte[] text = speech.getBytes(GBK);
            if (text.length > 240) throw new IllegalArgumentException("FK speech too long");
            payload += "FD00" + HEX.toHexDigits((byte)(text.length+2)) + "0101" + HEX.formatHex(text);
        } else if (sound.length > 0) {
            payload += frame(address,0x22,sound);
        }
        if (payload.length()>510) throw new IllegalArgumentException("FK serial payload too long");
        return payload;
    }

    public static String laneQr(int address,String url) {
        if (!StandardCharsets.US_ASCII.newEncoder().canEncode(url) || url.isBlank() || url.length()>180)
            throw new IllegalArgumentException("Invalid FK QR code");
        var out=new ByteArrayOutputStream();
        out.write(2); // three rows
        out.write(0); // until replaced
        out.write(1); // red
        out.writeBytes(url.getBytes(StandardCharsets.US_ASCII));
        return frame(address,0x28,out.toByteArray());
    }
}
