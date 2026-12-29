package cn.iocoder.yudao.module.parking.image;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.CameraSecrets;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OssServiceTest {
    @Test void qianyiSplitPicturesFollowPassageAndLaneScope() throws Exception {
        var db = org.springframework.jdbc.core.simple.JdbcClient.create(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:qyOss;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_pass_record(id bigint,tenant_id bigint,project_id bigint,device_id bigint,oss_full_path varchar,oss_plate_path varchar)").update();
        db.sql("INSERT INTO park_pass_record VALUES(1,1,2,3,NULL,NULL),(2,1,2,4,NULL,NULL)").update();
        var images = new ParkingImageService(null,null,null,db,null);
        var driver = new cn.iocoder.yudao.module.parkingdevice.driver.qianyi.QianyiDriver();
        var device = new cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext(
                3,1,2,4,"SN1","QY","","4.23","","ENTRY",true,true,false,"NONE","Product1");
        var json = new ObjectMapper();
        String base="/picture/A000001/0001aa00000d/20190329/10/20190329_101800_922";
        var result = json.createObjectNode().put("cmd","result").put("sn","SN1").put("msg_id","1562566753001402b681")
                .put("type","online").put("utc_ts",java.time.Instant.now().getEpochSecond()).put("plate_num","粤BD12345")
                .put("full_pic_path",base+".jpg").put("plate_pic_path",base+"_plate.jpg");
        var event = driver.decode(device,"/Product1/SN1/user/update",json.writeValueAsBytes(result)).getFirst();
        assertTrue(images.attachCameraImages(event,1));
        images.attachCameraImages(event,2);
        assertEquals(base.substring(1)+".jpg",OssService.objectKey("",db.sql("SELECT oss_full_path FROM park_pass_record WHERE id=1").query(String.class).single()));
        assertEquals(base+"_plate.jpg",db.sql("SELECT oss_plate_path FROM park_pass_record WHERE id=1").query(String.class).single());
        assertEquals(0,db.sql("SELECT COUNT(*) FROM park_pass_record WHERE id=2 AND oss_full_path IS NOT NULL").query(Integer.class).single());
        for (String bad : new String[]{"https://other/a.jpg","/picture/../a.jpg","/picture/a.jpg?key=x","/picture/a%2fb.jpg","/picture//a.jpg"}) {
            result.put("full_pic_path",bad).put("type","offline");
            var partial = driver.decode(device,"/Product1/SN1/user/update",json.writeValueAsBytes(result)).getFirst();
            assertTrue(partial.historical());
            assertFalse(partial.data().has("fullPicPath"));
            assertEquals(base+"_plate.jpg",partial.data().path("platePicPath").asText());
        }
    }

    @Test void acceptsRegionalAndBucketEndpoints() {
        for (String input : new String[]{"cn-shenzhen","oss-cn-shenzhen","oss-cn-shenzhen.aliyuncs.com",
                "https://example.oss-cn-shenzhen.aliyuncs.com/", "example.oss-cn-shenzhen.aliyuncs.com",
                "http://oss-cn-shenzhen-internal.aliyuncs.com"}) {
            assertEquals("cn-shenzhen", OssService.regionId(input,"example"));
        }
        for (String input : new String[]{"other.oss-cn-shenzhen.aliyuncs.com", "https://example.com",
                "https://oss-cn-shenzhen.aliyuncs.com/abc.jpg", "cn-shenzhen.aliyuncs.com.evil", ""}) {
            assertThrows(ServiceException.class,()->OssService.regionId(input,"example"));
        }
    }

    @Test void configLifecycle() throws Exception {
        var db = org.springframework.jdbc.core.simple.JdbcClient.create(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:oss;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_oss_service(id bigint auto_increment primary key,tenant_id bigint,name varchar,bucket varchar,region varchar,prefix varchar,enabled boolean,credentials varbinary)").update();
        db.sql("CREATE TABLE park_lane(tenant_id bigint,oss_service_id bigint,deleted int)").update();
        var access=mock(ProjectAccess.class);
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        var service=new OssService(access,db,new CameraSecrets(null,"test-master"));
        service.save(new OssService.Form(null,"test","example","https://example.oss-cn-shenzhen.aliyuncs.com","/a",true,"exampleid","test-secret"));
        var view=service.list().getFirst();
        assertEquals("a/",view.prefix());
        assertEquals("cn-shenzhen",view.region());
        assertEquals(0,view.lanes());
        service.save(new OssService.Form(view.id(),"test","example","cn-hangzhou","",false,"",""));
        assertFalse(service.options().getFirst().enabled());
        when(access.current()).thenReturn(new ProjectAccess.Scope(2,true,Set.of()));
        assertTrue(service.list().isEmpty());
        assertThrows(ServiceException.class,()->service.delete(view.id()));
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true,Set.of()));
        service.delete(view.id());
        assertTrue(service.options().isEmpty());
    }

    @Test void cameraPaths() {
        assertEquals("parking/2026/22.jpg", OssService.objectKey(OssService.prefix("/parking/"),"/2026/22.jpg"));
        assertEquals("a.jpg",OssService.objectKey("","/a.jpg"));
        for (String s : new String[]{"", "http://elsewhere/x","../a.jpg","a/../b","a%2fb","a?b","a\\b","x//y"}) {
            assertThrows(ServiceException.class,()->OssService.objectKey("parking/",s));
        }
    }

    @Test void credentialsStayPrivate() throws Exception {
        var secrets = new CameraSecrets(null,"local-test-only");
        byte[] data = secrets.sealOss(1,"example","test-secret");
        assertEquals("test-secret",secrets.openOss(1,"example",data));
        assertThrows(IllegalStateException.class,()->secrets.openOss(2,"example",data));
        assertThrows(IllegalStateException.class,()->secrets.openOss(1,"different",data));
        var form = new OssService.Form(null,"demo","example","cn-hangzhou","",true,"test-id","test-secret");
        assertFalse(new ObjectMapper().writeValueAsString(form).contains("test-"));
        assertFalse(form.toString().contains("test-"));
    }

    @Test void projectIsRequiredBeforeLookup() {
        var access=mock(ProjectAccess.class);
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,false,Set.of(2L)));
        assertThrows(ServiceException.class,()->new OssService(access,null,null).picture(3,1,false));
    }
}
