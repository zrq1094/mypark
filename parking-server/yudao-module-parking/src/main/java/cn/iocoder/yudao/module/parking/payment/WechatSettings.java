package cn.iocoder.yudao.module.parking.payment;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.ScanIdentity;
import cn.iocoder.yudao.module.parkingdevice.driver.huaxia.CameraSecrets;
import cn.iocoder.yudao.module.parkingpayment.WechatPay;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import me.chanjar.weixin.mp.api.impl.WxMpServiceHttpComponentsImpl;
import me.chanjar.weixin.mp.config.impl.WxMpDefaultConfigImpl;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class WechatSettings {
    private final ProjectAccess access;
    private final JdbcClient db;
    private final CameraSecrets cipher;
    private final ObjectMapper json;
    private final ParkingLedger ledger;
    private final StringRedisTemplate redis;
    private final ScanIdentity defaultIdentity;
    private final ObjectProvider<WechatPay> defaultPay;
    @Value("${MR_LANE_QR_URL:}") private String base;
    @Value("${MR_ENV:prod}") private String env;
    @Value("${MR_WECHAT_MP_APP_ID:}") private String defaultApp;
    @Value("${MR_SCAN_BROWSER_TEST:false}") private boolean local;
    private final Map<Long,Clients> clients=new ConcurrentHashMap<>();

    public record Form(long revision,String page,String mode,String appId,boolean pay,String merchant,String serial,
                       String publicId,String secret,String apiKey,String privatePem,String publicPem) {
        @Override public String toString(){return "WechatSettings[redacted]";}
    }
    public record View(long revision,String page,String mode,String appId,boolean pay,String merchant,String serial,
                       String publicId,boolean dev,boolean envCredentials,boolean hasSecret,boolean hasApiKey,
                       boolean hasPrivate,boolean hasPublic) {}
    private record Clients(long revision,ScanIdentity identity,WechatPay pay) {}
    private static String clean(String s){return Objects.toString(s,"").strip();}
    private static String keep(String next,String old){return clean(next).isEmpty()?old:clean(next);}
    private boolean dev(){return "dev".equals(env);}

    private Form stored(long tenant,long project) {
        return db.sql("SELECT settings FROM park_wechat_settings WHERE tenant_id=? AND project_id=?")
                .params(tenant,project).query((rs,i)->{
                    try {
                        return json.readValue(cipher.openOss(tenant,"wechat/settings/"+project,rs.getBytes(1)),Form.class);
                    } catch(Exception e) {throw CatalogErrors.invalid("读取微信配置失败，请检查服务端配置密钥");}
                }).optional().orElse(null);
    }

    private Form defaults(long project) {
        var pay=defaultPay.getIfAvailable();
        boolean enabled=pay!=null && pay.project()==project;
        return new Form(0,base,defaultApp.isBlank()?(dev() && local?"TEST":"OFF"):"WECHAT",
                defaultApp,enabled,"","","","","","","");
    }

    private long authorized(long project) {
        var scope=access.current();
        scope.require(project);
        if (db.sql("SELECT id FROM park_project WHERE tenant_id=? AND id=? AND deleted=0")
                .params(scope.tenantId(),project).query(Long.class).optional().isEmpty()) throw CatalogErrors.notFound();
        return scope.tenantId();
    }

    public View get(long project) {
        var form=stored(authorized(project),project);
        if (form==null) form=defaults(project);
        return new View(form.revision(),form.page(),form.mode(),form.appId(),form.pay(),form.merchant(),form.serial(),
                form.publicId(),dev(),!defaultApp.isBlank(),!form.secret().isEmpty(),!form.apiKey().isEmpty(),
                !form.privatePem().isEmpty(),!form.publicPem().isEmpty());
    }

    @Transactional
    public void save(long project,Form input) {
        long tenant=authorized(project);
        ledger.lockProject(tenant,project).orElseThrow(()->CatalogErrors.invalid("请先启用该停车场"));
        var prev=stored(tenant,project);
        if (prev==null) prev=defaults(project);
        if (prev.revision()!=input.revision()) throw CatalogErrors.invalid("配置已更新，请重新加载");
        var next=new Form(prev.revision()+1,clean(input.page()),clean(input.mode()),clean(input.appId()),input.pay(),
                clean(input.merchant()),clean(input.serial()),clean(input.publicId()),keep(input.secret(),prev.secret()),
                keep(input.apiKey(),prev.apiKey()),keep(input.privatePem(),prev.privatePem()),keep(input.publicPem(),prev.publicPem()));
        validate(next);
        if (!prev.appId().equals(next.appId()) && !prev.secret().isEmpty() && clean(input.secret()).isEmpty())
            throw CatalogErrors.invalid("更换 AppID 请重新填写 AppSecret");
        if (!prev.merchant().equals(next.merchant()) && !prev.privatePem().isEmpty()
                && (clean(input.privatePem()).isEmpty() || clean(input.apiKey()).isEmpty()))
            throw CatalogErrors.invalid("更换商户请重新上传私钥并填写 API v3 密钥");
        if (!prev.publicId().equals(next.publicId()) && !prev.publicPem().isEmpty() && clean(input.publicPem()).isEmpty())
            throw CatalogErrors.invalid("更换公钥 ID 请重新上传公钥");
        if (db.sql("""
                SELECT COUNT(*) FROM park_wx_trade WHERE tenant_id=? AND project_id=?
                  AND status='CREATED' AND expires_at>?
                """).params(tenant,project,ParkingLedger.utc(java.time.Instant.now())).query(Long.class).single()>0)
            throw CatalogErrors.invalid("当前有微信交易正在支付，请稍后修改配置");
        if ((!prev.mode().equals(next.mode()) || !prev.appId().equals(next.appId()))
                && !"OFF".equals(next.mode()) && !"OFF".equals(prev.mode()) && db.sql("""
                SELECT COUNT(*) FROM park_recognition r JOIN park_session s ON s.tenant_id=r.tenant_id
                  AND s.project_id=r.project_id AND s.active_plate=r.issued_plate
                WHERE r.tenant_id=? AND r.project_id=? AND r.issued_plate IS NOT NULL
                """).params(tenant,project).query(Long.class).single()>0)
            throw CatalogErrors.invalid("还有在场无牌车，请先核对出场再切换身份方式或公众号");
        paymentClient(project,next);
        byte[] bytes;
        try { bytes=cipher.sealOss(tenant,"wechat/settings/"+project,json.writeValueAsString(next)); }
        catch (Exception e) { throw CatalogErrors.invalid("配置加密失败，请检查服务端配置密钥"); }
        db.sql("""
            INSERT INTO park_wechat_settings(tenant_id,project_id,revision,settings,updated_by,updated_at)
            VALUES(?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE revision=VALUES(revision),settings=VALUES(settings),
              updated_by=VALUES(updated_by),updated_at=VALUES(updated_at)
            """).params(tenant,project,next.revision(),bytes,SecurityFrameworkUtils.getLoginUserId(),ParkingLedger.utc(java.time.Instant.now())).update();
    }

    private void validate(Form f) {
        if (!Set.of("OFF","TEST","WECHAT").contains(f.mode()) || ("TEST".equals(f.mode()) && !dev()))
            throw CatalogErrors.invalid("身份识别方式不可用");
        if (f.page().length()>128 || !f.page().matches("https?://[!-~]+"))
            throw CatalogErrors.invalid("请输入完整的扫码页面地址，最长 128 个字符");
        try {
            var uri=URI.create(f.page());
            if (uri.getHost()==null || uri.getUserInfo()!=null || uri.getFragment()!=null || uri.getQuery()!=null
                    || uri.getPort()>65535) throw new IllegalArgumentException();
        } catch(IllegalArgumentException e) {throw CatalogErrors.invalid("扫码地址不能包含账号、查询参数或片段");}
        if ("WECHAT".equals(f.mode()) && (!f.page().startsWith("https://") || !f.appId().matches("wx[A-Za-z0-9]{16}")
                || !f.secret().matches("[a-zA-Z0-9_-]{16,128}")))
            throw CatalogErrors.invalid("请填写 HTTPS 地址及有效的服务号 AppID 和 AppSecret");
        if (f.privatePem().length()>16384 || f.publicPem().length()>16384 || f.secret().length()>128
                || f.apiKey().length()>32 || f.merchant().length()>32 || f.publicId().length()>96
                || f.appId().length()>18 || f.serial().length()>64) throw CatalogErrors.invalid("参数长度超限");
        if (f.pay() && (!"WECHAT".equals(f.mode()) || !f.merchant().matches("[0-9]{6,32}")
                || !f.serial().matches("[0-9A-Fa-f]{8,64}") || !f.publicId().matches("PUB_KEY_ID_[0-9]+")
                || !f.apiKey().matches("[!-~]{32}") || !f.privatePem().startsWith("-----BEGIN PRIVATE KEY-----")
                || !f.publicPem().startsWith("-----BEGIN PUBLIC KEY-----")))
            throw CatalogErrors.invalid("请核对商户号、序列号、公钥 ID、32 位 API v3 密钥及两个 PEM 文件");
    }

    private Clients build(long project,Form f) {
        if ("OFF".equals(f.mode())) return new Clients(f.revision(),null,null);
        boolean test="TEST".equals(f.mode());
        if (test && !dev()) throw CatalogErrors.invalid("非开发环境禁止使用浏览器测试");
        var wx=test?null:new WxMpServiceHttpComponentsImpl();
        if (!test) {
            var config=new WxMpDefaultConfigImpl();
            config.setAppId(f.appId());
            config.setSecret(f.secret());
            wx.setWxMpConfigStorage(config);
        }
        var identity=new ScanIdentity(wx,redis,test?"":f.appId(),test?"":f.secret(),f.page(),env,test);
        return new Clients(f.revision(),identity,paymentClient(project,f));
    }

    private WechatPay paymentClient(long project,Form f) {
        if (!f.pay()) return null;
        try {
            return new WechatPay(f.appId(),project,f.merchant(),f.serial(),f.publicId(),f.apiKey(),
                    f.page(),f.privatePem(),f.publicPem());
        } catch(RuntimeException e) {throw CatalogErrors.invalid("无法读取支付密钥，请核对 PEM 文件与商户参数");}
    }

    private Clients current(long tenant,long project) {
        var f=stored(tenant,project);
        if (f==null) return new Clients(0,defaultIdentity,defaultPay.getIfAvailable());
        return clients.compute(project,(k,old)->old!=null && old.revision()==f.revision()?old:build(project,f));
    }

    public ScanIdentity identity(String token,String key) {
        var lane=token==null ? ledger.exitLane(key).orElseThrow(()->CatalogErrors.invalid("出口车道码已失效"))
                : ledger.scan(token,false).map(s->new ParkingLedger.ScanLane(s.tenantId(),s.projectId(),s.laneId()))
                        .orElseThrow(()->CatalogErrors.invalid("二维码已失效，请重新识别后扫码"));
        var result=current(lane.tenantId(),lane.projectId()).identity();
        if (result==null) throw CatalogErrors.invalid("该停车场已停用扫码，请联系岗亭");
        return result;
    }

    public long revision(long tenant,long project) {
        return db.sql("SELECT revision FROM park_wechat_settings WHERE tenant_id=? AND project_id=?")
                .params(tenant,project).query(Long.class).optional().orElse(0L);
    }

    public WechatPay payment(long tenant,long project) {
        var pay=current(tenant,project).pay();
        return pay!=null && pay.project()==project?pay:null;
    }

    public WechatPay callback(long project) {
        long tenant=db.sql("SELECT tenant_id FROM park_wechat_settings WHERE project_id=?")
                .param(project).query(Long.class).optional().orElseThrow(CatalogErrors::notFound);
        return Objects.requireNonNull(payment(tenant,project));
    }

    public String page(long tenant,long project) {
        var f=stored(tenant,project);
        return f==null ? base : "OFF".equals(f.mode())?"":f.page();
    }

    public String link(long project,long lane) {
        long tenant=authorized(project);
        String direction=db.sql("SELECT direction FROM park_lane WHERE tenant_id=? AND project_id=? AND id=? AND deleted=0")
                .params(tenant,project,lane).query(String.class).optional().orElseThrow(CatalogErrors::notFound);
        String page=page(tenant,project);
        if (page==null || page.isBlank()) throw CatalogErrors.invalid("请先在系统维护中启用扫码并设置地址");
        return laneUrl(db,page,tenant,project,lane,direction);
    }

    public static String laneUrl(JdbcClient db,String base,long tenant,long project,long lane,String direction) {
        String url=base+"?laneId="+lane;
        if (!"EXIT".equals(direction)) return url;
        String query="SELECT scan_key FROM park_lane WHERE tenant_id=? AND project_id=? AND id=? AND deleted=0";
        var key=db.sql(query).params(tenant,project,lane).query(String.class).optional();
        if (key.isEmpty()) {
            db.sql("UPDATE park_lane SET scan_key=? WHERE tenant_id=? AND project_id=? AND id=? AND deleted=0 AND scan_key IS NULL")
                    .params(UUID.randomUUID().toString().replace("-",""),tenant,project,lane).update();
            key=db.sql(query).params(tenant,project,lane).query(String.class).optional();
        }
        return url+"#lane="+key.orElseThrow(CatalogErrors::notFound);
    }
}
