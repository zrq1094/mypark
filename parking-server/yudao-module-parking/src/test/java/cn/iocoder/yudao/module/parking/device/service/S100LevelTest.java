package cn.iocoder.yudao.module.parking.device.service;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.device.service.S100LevelService.Levels;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class S100LevelTest {
    @Test void addressAndIndependentAdjustments() {
        var db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:s100levels;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("""
                CREATE TABLE park_s100_levels(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,
                serial varchar,channel_no int,address_no int,brightness int,speech_volume int,video_volume int,
                timed_enabled boolean,start_minute int,end_minute int,timed_volume int,
                PRIMARY KEY(tenant_id,project_id,lane_id,device_id,serial,channel_no,address_no))
                """).update();
        var control=mock(HuaxiaControlService.class);
        var led=mock(CameraLedService.class);
        var d=new DeviceContext(3,1,2,4,"SN","HX","","1.21","","ENTRY",true,true,false,"S100");
        when(control.device(3)).thenReturn(d);
        when(led.settings(d)).thenReturn(new CameraLedService.Settings(true,2,0,true,10));
        var service=new S100LevelService(db,control,led);
        var brightness=new Levels(50,null,null,null,null,null,null);
        var volume=new Levels(null,50,10,null,null,null,null);
        try (var auth=mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(7L);
            assertNull(service.last(3,2,0).brightness());
            assertThrows(ServiceException.class,()->service.apply(3,1,0,volume));
            assertThrows(ServiceException.class,()->service.apply(3,2,0,new Levels(20,20,20,null,null,null,null)));
            assertThrows(ServiceException.class,()->service.apply(3,2,0,new Levels(null,20,20,true,0,0,5)));
            service.apply(3,2,0,brightness);
            verify(control).dispatch(d,HuaxiaAction.LED,false,"调整显示亮度",7L,"0064FFFF0C01327762",2);
            service.apply(3,2,0,volume);
            verify(control).dispatch(d,HuaxiaAction.LED,false,"调整音量",7L,"0064FFFF0D02320A53DD",2);
            assertEquals(new Levels(50,50,10,null,null,null,null),service.last(3,2,0));
            service.apply(3,2,0,new Levels(null,70,30,true,1320,420,15));
            service.apply(3,2,0,brightness);
            assertEquals(new Levels(50,70,30,true,1320,420,15),service.last(3,2,0));
            when(led.settings(d)).thenReturn(new CameraLedService.Settings(true,2,3,true,10));
            assertNull(service.last(3,2,3).brightness());
            when(control.device(3)).thenReturn(new DeviceContext(3,1,2,4,"SN","HX","","1.21","","ENTRY",true,true,false,"FK"));
            assertThrows(ServiceException.class,()->service.apply(3,2,3,volume));
        }
    }
}
