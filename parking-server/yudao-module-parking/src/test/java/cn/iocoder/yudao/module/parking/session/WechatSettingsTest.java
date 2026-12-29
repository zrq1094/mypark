package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.payment.WechatSettings;
import cn.iocoder.yudao.module.parking.payment.WechatSettings.Form;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.CameraSecrets;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WechatSettingsTest {
    @Test void projectIsolationEncryptionUpdatesAndHotReload() throws Exception {
        var db=JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:wxsettings;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("CREATE TABLE park_project AS SELECT 1 tenant_id,2 id,1 enabled,0 deleted,20 capacity").update();
        db.sql("CREATE TABLE park_wechat_settings(tenant_id bigint,project_id bigint primary key,revision bigint,settings blob,updated_by bigint,updated_at timestamp)").update();
        db.sql("CREATE TABLE park_wx_trade(tenant_id bigint,project_id bigint,status varchar,expires_at timestamp)").update();
        db.sql("CREATE TABLE park_lane AS SELECT 1 tenant_id,2 project_id,3 id,0 deleted,'EXIT' direction,CAST(NULL AS varchar(32)) scan_key").update();
        var access=mock(ProjectAccess.class);
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,false,Set.of(2L)));
        var ledger=spy(new ParkingLedger(db));
        var json=new ObjectMapper();
        var settings=new WechatSettings(access,db,new CameraSecrets(null,"test-master"),json,ledger,null,null,mock(ObjectProvider.class));
        ReflectionTestUtils.setField(settings,"env","prod");
        ReflectionTestUtils.setField(settings,"base","https://default.test/h5/lane.html");
        ReflectionTestUtils.setField(settings,"defaultApp","");
        String page="https://a.test/h5/lane.html", app="wx1234567890123456", secret="test-secret-123456789";
        var form=new Form(0,page,"WECHAT",app,false,"","","",secret,"","","");
        assertThrows(ServiceException.class,()->settings.save(3,form));
        assertThrows(ServiceException.class,()->settings.save(2,new Form(0,page,"TEST","",false,"","","","","","","")));
        assertThrows(ServiceException.class,()->settings.save(2,new Form(0,page,"WECHAT",app,true,"","","",secret,"","","")));
        try(var auth=mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(9L);
            settings.save(2,form);
            assertEquals(1,settings.get(2).revision());
            assertTrue(settings.get(2).hasSecret());
            assertFalse(json.writeValueAsString(settings.get(2)).contains(secret));
            assertFalse(new String(db.sql("SELECT settings FROM park_wechat_settings").query(byte[].class).single()).contains(secret));
            doReturn(Optional.of(new ParkingLedger.ScanLane(1,2,3))).when(ledger).exitLane("test");
            assertNotNull(settings.identity(null,"test"));
            assertEquals(page,settings.page(1,2));
            assertEquals("https://default.test/h5/lane.html",settings.page(5,2));
            String url=settings.link(2,3);
            assertTrue(url.startsWith(page+"?laneId=3#lane="));
            assertEquals(url,settings.link(2,3));
            assertThrows(ServiceException.class,()->settings.save(2,form));
            settings.save(2,new Form(1,page,"OFF",app,false,"","","","","","",""));
            assertTrue(settings.get(2).hasSecret());
            assertEquals("",settings.page(1,2));
            assertThrows(ServiceException.class,()->settings.identity(null,"test"));
        }
    }
}
