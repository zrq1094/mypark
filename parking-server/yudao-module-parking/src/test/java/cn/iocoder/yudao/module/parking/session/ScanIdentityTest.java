package cn.iocoder.yudao.module.parking.session;

import cn.iocoder.yudao.module.parking.session.service.ScanIdentity;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.common.bean.oauth2.WxOAuth2AccessToken;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.HashMap;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScanIdentityTest {
    @Test void failClosedExceptExplicitLocalTest() {
        for (String env:new String[]{"dev","prod"}) {
            var id=new ScanIdentity(null,null,"","","http://local",env,true);
            if ("prod".equals(env)) assertThrows(ServiceException.class,()->id.resolve("x","alice",null,null));
            else assertTrue(id.resolve("x","alice",null,null).test());
        }
        var partial=new ScanIdentity(null,null,"app","","https://example.com/scan","dev",true);
        assertThrows(ServiceException.class,()->partial.resolve("x","alice",null,null));
    }

    @Test void sameOpenIdAcrossPhonesAndSingleUseState() throws Exception {
        var redis=mock(StringRedisTemplate.class,RETURNS_DEEP_STUBS);
        var values=redis.opsForValue();
        var cache=new HashMap<String,String>();
        doAnswer(i->{cache.put(i.getArgument(0),i.getArgument(1));return null;})
                .when(values).set(anyString(),anyString(),any(java.time.Duration.class));
        when(values.getAndDelete(anyString())).thenAnswer(i->cache.remove((String)i.getArgument(0)));
        var wx=mock(WxMpService.class,RETURNS_DEEP_STUBS);
        when(wx.getWxMpConfigStorage().getAppId()).thenReturn("app");
        var oauth=wx.getOAuth2Service();
        when(oauth.buildAuthorizationUrl(anyString(),eq("snsapi_base"),anyString())).thenAnswer(i->i.getArgument(2));
        var access=new WxOAuth2AccessToken();
        access.setOpenId("alice");
        when(oauth.getAccessToken("good")).thenReturn(access);
        var id=new ScanIdentity(wx,redis,"app","secret","https://example.com/h5/lane.html","dev",true);
        for (String phone:new String[]{"one","two"}) {
            String state=id.resolve("target",phone,null,null).authorizeUrl();
            assertEquals("wx:app:alice",id.resolve("target",phone,state,"good").identity());
            assertThrows(ServiceException.class,()->id.resolve("target",phone,state,"good"));
        }
        String state=id.resolve("target","a",null,null).authorizeUrl();
        assertThrows(ServiceException.class,()->id.resolve("different","a",state,"good"));
    }
}
