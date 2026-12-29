package cn.iocoder.yudao.module.parking.device.service;

import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.HuaxiaAction;
import cn.iocoder.yudao.module.parkingdevice.driver.led.S100Protocol;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class S100VacancyTest {
    @Test void displayRefreshAndHide() {
        var db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:vacancy;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("""
                CREATE TABLE park_camera_led(tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,
                serial varchar,board_type varchar,enabled boolean,channel_no int,address_no int,voice boolean,
                seconds_on int,vacancy_enabled boolean,vacancy_requested_at timestamp(3),
                PRIMARY KEY(tenant_id,project_id,lane_id,device_id,serial,board_type))
                """).update();
        db.sql("CREATE TABLE park_device(id bigint,tenant_id bigint,project_id bigint,lane_id bigint,code varchar,board_type varchar,enabled int,deleted int,online int)").update();
        db.sql("CREATE TABLE park_project(id bigint,tenant_id bigint,capacity int,enabled int,deleted int,release_days int)").update();
        db.sql("CREATE TABLE park_session(tenant_id bigint,project_id bigint,active_plate varchar,entry_at timestamp)").update();
        db.sql("CREATE TABLE park_device_command(id bigint,tenant_id bigint,project_id bigint,lane_id bigint,device_id bigint,simulated int,command_type varchar,reason varchar,status varchar,created_at timestamp)").update();
        db.sql("INSERT INTO park_device VALUES(3,1,2,4,'SN','S100',1,0,1)").update();
        db.sql("INSERT INTO park_project VALUES(2,1,301,1,0,90)").update();
        db.sql("INSERT INTO park_session VALUES(1,2,'A',now()),(1,2,'B',null),(1,2,null,now()),(1,3,'C',now()),(2,2,'D',now())").update();
        var control=mock(HuaxiaControlService.class);
        var store=mock(DeviceStore.class);
        var d=new DeviceContext(3,1,2,4,"SN","HX","","1.21","","ENTRY",true,true,false,"S100");
        when(control.device(3)).thenReturn(d);
        when(store.byId(3)).thenReturn(Optional.of(d));
        var led=new CameraLedService(db,store,control,org.mockito.Mockito.mock(cn.iocoder.yudao.module.parking.payment.WechatSettings.class));
        var job=new S100VacancyService(db,store,control,new ParkingLedger(db));
        assertFalse(led.get(3).vacancyEnabled());
        led.save(3,new CameraLedService.Settings(true,2,15,true,12,true));
        assertTrue(led.get(3).vacancyEnabled());
        job.refresh();
        verify(control).dispatch(d,HuaxiaAction.LED,false,"余位显示 300",null,S100Protocol.vacancy(15,true,0,300),2);
        var now=LocalDateTime.now(ZoneOffset.UTC);
        db.sql("INSERT INTO park_device_command VALUES(1,1,2,4,3,0,'HX_LED','余位显示 300','EXECUTED',?)").param(now.plusSeconds(1)).update();
        job.refresh();
        verify(control,times(1)).dispatch(any(),any(),anyBoolean(),anyString(),isNull(),anyString(),anyInt());
        db.sql("UPDATE park_project SET capacity=0").update();
        db.sql("UPDATE park_device_command SET reason='PAYMENT_REQUIRED',created_at=?").param(now.minusMinutes(5)).update();
        job.refresh();
        db.sql("INSERT INTO park_device_command VALUES(2,1,2,4,3,0,'HX_LED','调整音量','EXECUTED',?)").param(now.minusMinutes(1)).update();
        job.refresh();
        db.sql("DELETE FROM park_device_command WHERE id=2").update();
        db.sql("UPDATE park_device_command SET reason='PENDING_ENTRY',created_at=?").param(now).update();
        job.refresh();
        verify(control,times(1)).dispatch(any(),any(),anyBoolean(),anyString(),isNull(),anyString(),anyInt());
        db.sql("UPDATE park_device_command SET created_at=?").param(now.minusMinutes(1)).update();
        job.refresh();
        verify(control).dispatch(d,HuaxiaAction.LED,false,"余位显示 0",null,S100Protocol.vacancy(15,true,0,0),2);
        led.save(3,new CameraLedService.Settings(true,2,15,true,12,false));
        db.sql("UPDATE park_device SET online=0").update();
        job.refresh();
        db.sql("UPDATE park_device SET online=1").update();
        job.refresh();
        db.sql("UPDATE park_device_command SET reason='关闭余位显示',created_at=?").param(now.plusMinutes(1)).update();
        job.refresh();
        db.sql("DELETE FROM park_device_command").update();
        job.refresh();
        verify(control).dispatch(d,HuaxiaAction.LED,false,"关闭余位显示",null,S100Protocol.vacancy(15,false,0,0),2);
    }
}
