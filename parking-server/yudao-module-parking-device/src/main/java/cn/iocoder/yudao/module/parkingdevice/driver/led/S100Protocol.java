package cn.iocoder.yudao.module.parkingdevice.driver.led;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.HexFormat;
import java.util.List;

/** V2.8 §0x6F, using the byte delimiters in the manufacturer's page 21 example. */
public final class S100Protocol {
    private static final Charset GBK = Charset.forName("GBK");
    private static final HexFormat HEX = HexFormat.of().withUpperCase();
    public record Line(String text, int rgb, int mode) {}

    public static String display(int address, int seconds, List<Line> lines, String voice) {
        if (address < 0 || address > 255 || seconds < 0 || seconds > 253 || lines.isEmpty() || lines.size() > 4)
            throw new IllegalArgumentException("Invalid LED parameters");
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{(byte) address, 0x64, -1, -1, 0x6F, 0, 0, (byte)seconds, (byte)lines.size()});
        for (int i=0; i<lines.size(); i++) {
            var line = lines.get(i);
            byte[] text = line.text().getBytes(GBK);
            if (text.length > 32) throw new IllegalArgumentException("LED line exceeds 32 bytes");
            int color = line.rgb();
            out.writeBytes(new byte[]{(byte)i, (byte)line.mode(), 1, 5, 0, 3, 0,
                    (byte)(color>>16), (byte)(color>>8), (byte)color, 0, (byte)text.length});
            out.writeBytes(text);
            out.write(i == lines.size()-1 ? 0 : 0x0D);
        }
        byte[] speech = voice.getBytes(GBK);
        out.write(0x0A);
        out.write(speech.length);
        out.writeBytes(speech);
        out.write(0);
        return finish(out);
    }

    // V2.8 pp.22,26. Both examples exclude NUL from field lengths but include it in DL.
    public static String laneQr(int address, boolean entry, String url) {
        return qrPage(address, entry, url, entry ? "无牌车扫码入场" : "扫码缴费", "");
    }

    static String qrPage(int address, boolean entry, String url, String text, String voice) {
        return qrPage(address,entry,url,text,voice,false,0);
    }

    public static String paymentQr(int address, String url, String text, boolean speak, int seconds) {
        return qrPage(address,false,url,text,"",speak,seconds);
    }

    private static String qrPage(int address, boolean entry, String url, String text, String voice,
                                 boolean speak, int seconds) {
        if (seconds < 0 || seconds > 255) throw new IllegalArgumentException("Invalid display time");
        if (address < 0 || address > 255 || !url.matches("[!-~]+"))
            throw new IllegalArgumentException("Invalid QR parameters");
        var out = new ByteArrayOutputStream();
        byte[] qr = (url + '\0').getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] label = (text + '\0').getBytes(GBK);
        byte[] speech = (voice + '\0').getBytes(GBK);
        out.writeBytes(new byte[]{(byte)address, 0x64, -1, -1, (byte)(entry ? 0xE7 : 0xE1), 0});
        if (entry) {
            out.writeBytes(new byte[9]); // ST=0, continuous display
            out.write(qr.length - 1);
            out.write(label.length - 1);
            out.write(speech.length - 1);
        } else {
            out.writeBytes(new byte[]{1,0,0,(byte)seconds,0, -1,0,0,0, 0,0,0,0}); // red
            out.write(qr.length - 1);
            out.write(label.length - 1);
            out.write(speak ? 0x81 : 0x80);
            out.write(0); // 49x49
            out.writeBytes(new byte[15]);
        }
        out.writeBytes(qr);
        out.writeBytes(label);
        if (entry) out.writeBytes(speech);
        return finish(out);
    }

    // V2.8 p.11. A null schedule sends only TVL and AVL, without changing timed volume.
    public static String brightness(int address, int light) {
        if (light < 10 || light > 100) throw new IllegalArgumentException("Invalid S100 brightness");
        return adjustment(address,0x0C,light);
    }

    public static String volume(int address, int speech, int video, Boolean schedule,
                                int startMinute, int endMinute, int timedVolume) {
        if (speech < 0 || speech > 100 || video < 0 || video > 100)
            throw new IllegalArgumentException("Invalid S100 volume");
        if (schedule == null) return adjustment(address,0x0D,speech,video);
        if (!schedule) return adjustment(address,0x0D,speech,video,0,0,0,0,0,0);
        if (startMinute < 0 || startMinute >= 1440 || endMinute < 0 || endMinute >= 1440
                || startMinute == endMinute || timedVolume < 0 || timedVolume > 100)
            throw new IllegalArgumentException("Invalid S100 volume schedule");
        return adjustment(address,0x0D,speech,video,1,startMinute/60,startMinute%60,endMinute/60,endMinute%60,timedVolume);
    }

    private static String adjustment(int address, int command, int... values) {
        if (address < 0 || address > 255) throw new IllegalArgumentException("Invalid S100 address");
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{(byte)address,0x64,-1,-1,(byte)command,0});
        for (int value : values) out.write(value);
        return finish(out);
    }

    // V2.8 p.24, E3. ST=0 keeps the page visible until another display command.
    public static String vacancy(int address, boolean visible, int seconds, int spaces) {
        if (address < 0 || address > 255 || seconds < 0 || seconds > 255 || spaces < 0)
            throw new IllegalArgumentException("Invalid vacancy parameters");
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{(byte)address,0x64,-1,-1,(byte)0xE3,0,
                (byte)(visible ? 1 : 0),0,0,(byte)seconds,0});
        for (int shift=0; shift<32; shift+=8) out.write(spaces >>> shift);
        return finish(out);
    }

    private static String finish(ByteArrayOutputStream out) {
        if (out.size()+2 > 255) throw new IllegalArgumentException("RS485 frame exceeds 255 bytes");
        byte[] body = out.toByteArray();
        body[5] = (byte)(body.length-6);
        int crc = crc16(body);
        return HEX.formatHex(body) + HEX.toHexDigits((byte)crc) + HEX.toHexDigits((byte)(crc>>8));
    }

    private static int crc16(byte[] bytes) {
        int crc = 0xFFFF;
        for (byte b : bytes) {
            crc ^= b & 255;
            for (int i=0; i<8; i++) crc = (crc>>>1) ^ ((crc & 1)==0 ? 0 : 0xA001);
        }
        return crc;
    }

    public static void readAck(String hex, ObjectNode data) {
        byte[] b = HEX.parseHex(hex);
        if (b.length == 9 && b[1]==0x64 && b[2]==-1 && b[3]==-1 && (b[4]==0x0C || b[4]==0x0D || b[4]==0x6F || b[4]==(byte)0xE1 || b[4]==(byte)0xE7 || b[4]==(byte)0xE3) && b[5]==1 && crc16(b)==0)
            data.put("address",b[0]&255).put("ledCommand",b[4]&255).put("ledAck",b[6]&255);
    }
}
