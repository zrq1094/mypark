package cn.iocoder.yudao.module.parking.session.service;

import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.hutool.crypto.digest.DigestUtil;
import me.chanjar.weixin.mp.api.WxMpService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

@Service
public class ScanIdentity {
    private final WxMpService wx;
    private final StringRedisTemplate redis;
    private final String appId;
    private final String callback;
    private final boolean local;
    private final boolean configured;

    public ScanIdentity(WxMpService wx, StringRedisTemplate redis,
                        @Value("${MR_WECHAT_MP_APP_ID:}") String appId,
                        @Value("${MR_WECHAT_MP_SECRET:}") String secret,
                        @Value("${MR_LANE_QR_URL:}") String callback,
                        @Value("${MR_ENV:prod}") String environment,
                        @Value("${MR_SCAN_BROWSER_TEST:false}") boolean test) {
        this.wx=wx;
        this.redis=redis;
        this.appId=appId;
        this.callback=callback;
        this.local="dev".equals(environment) && test && appId.isBlank() && secret.isBlank();
        this.configured=!appId.isBlank() && !secret.isBlank() && callback.matches("https://[^?#\\s]+");
    }

    public record Result(String identity,String authorizeUrl,boolean test) {}

    public Result resolve(String target,String nonce,String state,String code) {
        if (local) return new Result(nonce,null,true);
        if (!configured || !appId.equals(wx.getWxMpConfigStorage().getAppId()))
            throw CatalogErrors.invalid("车场尚未配置微信网页授权，请联系岗亭");
        String fingerprint=DigestUtil.sha256Hex(appId+":"+target+":"+nonce);
        String prefix="parking:scan:oauth:";
        if (code==null && state==null) {
            String next=UUID.randomUUID().toString().replace("-","");
            redis.opsForValue().set(prefix+next,fingerprint,Duration.ofMinutes(3));
            return new Result(null,wx.getOAuth2Service().buildAuthorizationUrl(callback,"snsapi_base",next),false);
        }
        if (state==null || code==null || !fingerprint.equals(redis.opsForValue().getAndDelete(prefix+state)))
            throw CatalogErrors.invalid("微信授权已失效，请重新扫码");
        String openId;
        try {
            openId=wx.getOAuth2Service().getAccessToken(code).getOpenId();
        } catch (Exception ex) {
            throw CatalogErrors.invalid("微信授权未完成，请重新扫码");
        }
        if (openId==null || openId.isBlank()) throw CatalogErrors.invalid("无法确认微信身份，请重新扫码");
        return new Result("wx:"+appId+":"+openId,null,false);
    }
}
