import cn.iocoder.yudao.module.parkingdevice.core.driver.DeviceDriver;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaDriver;
import cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiDriver;
import cn.iocoder.yudao.module.parkingdevice.driver.vz.VzDriver;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;

// Run immediately after TestPacketFixtures, using the parking device module's classpath.
public class VerifyFrames {
    public static void main(String[] args) throws Exception {
        var json=new ObjectMapper();
        for (DeviceDriver drv: List.of(new HuaxiaDriver(json,null),new VzDriver(json),new QianyiDriver())) {
            String brand=drv.getBrand();
            String version=switch(brand){case "HX"->"1.21";case "QY"->"4.23";default->"1.0";};
            var d=new DeviceContext(1,1,1,1,"SIM-LOAD-001",brand,"",version,"","ENTRY",true,true,true);
            if (!drv.supports(d)) throw new AssertionError(brand);
            for (String kind:List.of("DEVICE_ONLINE","HEARTBEAT","PLATE_RECOGNITION","HISTORY","COMMAND_REPLY")){
                String[] input=Files.readString(Path.of(args[0],brand+"-"+kind+".txt")).split("\n",2);
                var ev=drv.decode(d,input[0],input[1].getBytes(StandardCharsets.UTF_8)).getFirst();
                boolean history=kind.equals("HISTORY");
                String expected=history ? (brand.equals("HX")?"PLATE_RECOGNITION":"HISTORY_RECORD")
                    : brand.equals("VZ")&&kind.equals("DEVICE_ONLINE")?"HEARTBEAT":kind;
                if (!ev.eventType().name().equals(expected)||history!=ev.historical()) throw new AssertionError(kind);
                if (kind.equals("COMMAND_REPLY") && !"ok".equals(ev.data().path("status").asText())) throw new AssertionError(kind);
                if (history || kind.equals("PLATE_RECOGNITION")) {
                    if (!"湘A12345".equals(ev.plateNo()) || history!=ev.observationOnly()) throw new AssertionError("recognition");
                    for (String field: List.of("fullPic","platePic")){
                        String pic=ev.data().get(field).textValue();
                        if(ev.data().path(field+"Len").asInt(pic.length())!=pic.length())throw new AssertionError("length");
                        var image=ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(pic)));
                        if (image==null || image.getWidth()!=(field.equals("fullPic")?640:192))throw new AssertionError("invalid photo");
                    }
                }
                System.out.println(brand+" "+kind+" -> "+ev.eventType()+" OK");
            }
        }
    }
}
