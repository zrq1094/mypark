package cn.iocoder.yudao.module.parkingpayment;

import com.wechat.pay.java.core.RSAPublicKeyConfig;
import com.wechat.pay.java.core.notification.NotificationParser;
import com.wechat.pay.java.core.notification.RequestParam;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import com.wechat.pay.java.service.payments.jsapi.model.*;
import com.wechat.pay.java.service.payments.model.Transaction;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.Map;

@Component
@ConditionalOnProperty(name="MR_WX_PAY_ENABLED",havingValue="true")
public class WechatPay {
    private final JsapiServiceExtension jsapi;
    private final NotificationParser parser;
    private final String app,merchant,notifyUrl;
    private final long project;

    @org.springframework.beans.factory.annotation.Autowired
    public WechatPay(@Value("${MR_WECHAT_MP_APP_ID}") String app,
                     @Value("${MR_WX_PAY_PROJECT}") long project,
                     @Value("${MR_WX_MERCHANT}") String merchant,
                     @Value("${MR_WX_SERIAL}") String serial,
                     @Value("${MR_WX_PUBLIC_ID}") String publicId,
                     @Value("${MR_WX_API_V3_KEY}") String apiKey,
                     @Value("${MR_LANE_QR_URL}") String page) {
        this(app,project,merchant,serial,publicId,apiKey,page,null,null);
    }

    public WechatPay(String app,long project,String merchant,String serial,String publicId,String apiKey,
                     String page,String privatePem,String publicPem) {
        if (!page.startsWith("https://") || app.isBlank() || merchant.isBlank() || project<=0)
            throw new IllegalStateException("请配置微信支付商户、项目及 HTTPS 回调域名");
        this.app=app;
        this.project=project;
        this.merchant=merchant;
        notifyUrl=java.net.URI.create(page).resolve("/admin-api/parking/unplated/notify").toString()
                +(privatePem==null ? "" : "?projectId="+project);
        var builder=new RSAPublicKeyConfig.Builder().merchantId(merchant).merchantSerialNumber(serial);
        if (privatePem==null) builder.privateKeyFromPath("/run/parking-wx/apiclient_key.pem")
                .publicKeyFromPath("/run/parking-wx/wechatpay_public.pem");
        else builder.privateKey(privatePem).publicKey(publicPem);
        var config=builder.publicKeyId(publicId).apiV3Key(apiKey).build();
        jsapi=new JsapiServiceExtension.Builder().config(config).build();
        parser=new NotificationParser(config);
    }

    public long project() { return project; }

    public Map<String,String> prepay(String trade,String openId,long cents,Instant expires) {
        var request=new PrepayRequest();
        request.setAppid(app);
        request.setMchid(merchant);
        request.setDescription("临时停车费");
        request.setOutTradeNo(trade);
        request.setNotifyUrl(notifyUrl);
        request.setTimeExpire(expires.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
        var amount=new Amount();
        amount.setTotal(Math.toIntExact(cents));
        amount.setCurrency("CNY");
        request.setAmount(amount);
        var payer=new Payer();
        payer.setOpenid(openId);
        request.setPayer(payer);
        var result=jsapi.prepayWithRequestPayment(request);
        return Map.of("appId",result.getAppId(),"timeStamp",result.getTimeStamp(),"nonceStr",result.getNonceStr(),
                "package",result.getPackageVal(),"signType",result.getSignType(),"paySign",result.getPaySign());
    }

    public record Receipt(String trade,String transaction,String openId,long cents) {}

    public Receipt verify(String serial,String timestamp,String nonce,String signature,String body) {
        var request=new RequestParam.Builder().serialNumber(serial).timestamp(timestamp).nonce(nonce)
                .signature(signature).body(body).build();
        var tx=parser.parse(request,Transaction.class);
        if (!app.equals(tx.getAppid()) || !merchant.equals(tx.getMchid())
                || tx.getTradeState()!=Transaction.TradeStateEnum.SUCCESS || !"CNY".equals(tx.getAmount().getCurrency())
                || tx.getTransactionId()==null || tx.getTransactionId().isBlank())
            throw new IllegalArgumentException("微信支付通知无效");
        return new Receipt(tx.getOutTradeNo(),tx.getTransactionId(),tx.getPayer().getOpenid(),tx.getAmount().getTotal());
    }
}
