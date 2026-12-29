package cn.iocoder.yudao.module.parking.device;

import cn.iocoder.yudao.module.parking.device.service.*;
import cn.iocoder.yudao.module.parking.image.ParkingImageService;
import cn.iocoder.yudao.module.parkingdevice.core.model.*;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.mqtt.MqttTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Instant;
import java.util.Optional;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class ManualOpenFeedbackTest {
    @Test void captureMatchesOnceAndStoresValidatedImage() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:captureImage;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db = JdbcClient.create(ds);
        db.sql("""
            CREATE TABLE park_device_command AS SELECT 1 id, CAST(NULL AS VARCHAR) event_id, 1 tenant_id,2 project_id,4 lane_id,3 device_id,
                'id' capture_request,'HX_OPEN' command_type,0 simulated,'EXECUTED' status,
                CAST(NULL AS BIGINT) capture_image_id,CAST(NULL AS VARCHAR) capture_path,CURRENT_TIMESTAMP replied_at
            """).update();
        db.sql("""
            CREATE TABLE park_image(id bigint auto_increment primary key,tenant_id int,project_id int,
                storage_key varchar,media_type varchar,byte_count int,width_px int,height_px int,uploader_id bigint)
            """).update();
        var storage = mock(cn.iocoder.yudao.module.parking.image.StorageProvider.class);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds));
        var images = new ParkingImageService(null,null,storage,db,tx);
        var device = new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true);
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(100,100,1),"png",out);
        var data = new ObjectMapper().createObjectNode().put("whichMsg","other")
                .put("pic",java.util.Base64.getEncoder().encodeToString(out.toByteArray()));
        var event = new DeviceEvent(device,"report",EventType.IMAGE_UPLOAD,Instant.now(),false,data);
        images.attachCapture(event);
        verifyNoInteractions(storage);
        data.put("whichMsg","id");
        images.attachCapture(event);
        images.attachCapture(event);
        verify(storage).store(anyString(),any());
        assertEquals(1L,db.sql("SELECT capture_image_id FROM park_device_command").query(Long.class).single());
        db.sql("""
            CREATE TABLE park_pass_record(id bigint,tenant_id int,project_id int,lane_id int,device_id int,
              event_id varchar,historical int,image_id bigint,oss_full_path varchar)
            """).update();
        db.sql("INSERT INTO park_pass_record VALUES(8,1,2,4,3,'manual-1',0,NULL,NULL),(9,1,2,4,3,'desk-2',0,NULL,NULL)").update();
        db.sql("UPDATE park_device_command SET event_id='manual-1',capture_image_id=NULL").update();
        data.remove("pic");
        data.put("picPath","lane/one.jpg");
        images.attachCapture(event);
        data.put("picPath","lane/two.jpg");
        images.attachCapture(event);
        assertEquals("lane/one.jpg",db.sql("SELECT oss_full_path FROM park_pass_record WHERE id=8").query(String.class).single());
        assertEquals(0,db.sql("SELECT COUNT(*) FROM park_pass_record WHERE id=9 AND oss_full_path IS NOT NULL").query(Integer.class).single());
    }

    @Test void onlyOneCaptureAndPromptForManualSuccess() throws Exception {
        var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:manualOpen;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("""
            CREATE TABLE park_device_command(command_id varchar,tenant_id int,project_id int,lane_id int,device_id int,
              command_type varchar,operator_id int,event_id varchar,simulated int,status varchar,capture_request varchar)
            """).update();
        var json = new ObjectMapper();
        var led = mock(CameraLedService.class);
        var store = mock(DeviceStore.class);
        var mqtt = mock(MqttTransport.class);
        var service = new ManualOpenFeedback(db,store,led,mock(ParkingImageService.class),mqtt,json);
        var device = new DeviceContext(3,1,2,4,"HX001","HX","","1.21","","ENTRY",true,true);
        when(store.byId(3)).thenReturn(Optional.of(device));
        db.sql("INSERT INTO park_device_command VALUES('id',1,2,4,3,'HX_OPEN',7,'auto',0,'EXECUTED',NULL)").update();
        var e = new DeviceEvent(device,"id",EventType.COMMAND_REPLY,Instant.now(),false,json.createObjectNode().put("status","ok"));
        service.handle(e);
        db.sql("UPDATE park_device_command SET event_id=NULL,status='FAILED'").update();
        service.handle(e);
        verifyNoInteractions(led,mqtt);
        db.sql("UPDATE park_device_command SET status='EXECUTED'").update();
        service.handle(e);
        service.handle(e);
        verify(led).manualOpen(device);
        var sent = org.mockito.ArgumentCaptor.forClass(EncodedCommand.class);
        verify(mqtt).publishOnce(sent.capture(),anyLong());
        assertEquals("/device/HX001/get",sent.getValue().topic());
        var body = json.readTree(sent.getValue().payload());
        assertEquals("capture",body.path("cmd").asText());
        assertEquals(db.sql("SELECT capture_request FROM park_device_command").query(String.class).single(),body.path("msgId").asText());
        for (String prefix : java.util.List.of("manual-", "desk-")) {
            db.sql("UPDATE park_device_command SET event_id=?,capture_request=NULL").param(prefix+"1").update();
            service.handle(e);
            service.handle(e);
        }
        verify(mqtt,times(3)).publishOnce(any(),anyLong());
        verifyNoMoreInteractions(led);
    }
}
