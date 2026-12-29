package cn.iocoder.yudao.module.parking.payment;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
public class CouponService {
    private final ProjectAccess access;
    private final JdbcClient db;
    private final ParkingLedger ledger;
    public record Issue(@Positive long projectId,@NotBlank @Size(max=100) String name,@Size(max=24) String plate,
                        @Positive @Max(100000000) Long amount,@Positive long start,@Positive long end,
                        @NotBlank @Size(max=40) String requestId){}
    public record Use(@Positive long projectId,@Positive long orderId,@Positive long passageId,
                      @NotBlank String plate,@Positive long due,@NotBlank @Size(max=40) String code,
                      @NotBlank @Size(max=40) String requestId){}
    public record Quote(long original,long discount,long net,long ticket){}
    public record Change(long projectId,long id,@NotNull String status){}

    private long lock(long p){
        var scope=access.current();
        scope.require(p);
        ledger.lockProject(scope.tenantId(),p).orElseThrow(CatalogErrors::notFound);
        return scope.tenantId();
    }
    private static LocalDateTime time(long ms){return ParkingLedger.utc(Instant.ofEpochMilli(ms));}
    private static Long user(){return SecurityFrameworkUtils.getLoginUserId();}

    public String issue(Issue f,boolean operator){
        long p=f.projectId(),t=lock(p);
        var prior=db.sql("SELECT code FROM park_coupon WHERE tenant_id=? AND project_id=? AND request_id=? AND issued_by=?")
                .params(t,p,f.requestId(),user()).query(String.class).optional();
        if(prior.isPresent()) return prior.get();
        if(f.start()>=f.end() || f.end()<=System.currentTimeMillis() || f.end()>253402300799000L)
            throw CatalogErrors.invalid("请检查有效期，截止时间必须晚于当前时间及开始时间");
        Long merchant=db.sql("""
            SELECT id FROM park_coupon_merchant WHERE tenant_id=? AND project_id=? AND user_id=? FOR UPDATE
            """).params(t,p,user()).query(Long.class).optional().orElse(null);
        if(merchant==null && !operator) throw CatalogErrors.invalid("当前账号尚未绑定本车场商家");
        if(merchant!=null){
            if(db.sql("""
                UPDATE park_coupon_merchant SET issued_count=issued_count+1
                WHERE tenant_id=? AND project_id=? AND id=? AND user_id=? AND enabled=1
                AND (issue_limit=0 OR issued_count<issue_limit)
                AND ((?=1 AND allow_free=1) OR (?=0 AND max_cents>=? AND max_cents>0))
                """).params(t,p,merchant,user(),f.amount()==null?1:0,f.amount()==null?1:0,f.amount()==null?0:f.amount()).update()!=1)
                throw CatalogErrors.invalid("商家已停用、发券张数已达上限或券种金额超出授权");
        }
        String code=UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT);
        String plate=f.plate()==null || f.plate().isBlank()?null:f.plate().strip().toUpperCase(Locale.ROOT);
        db.sql("""
            INSERT INTO park_coupon(tenant_id,project_id,code,name,amount_cents,status,plate_no,starts_at,ends_at,issued_by,issued_at,request_id,merchant_id)
            VALUES(?,?,?,?,?,'ENABLED',?,?,?,?,?,?,?)
            """).params(t,p,code,f.name().strip(),f.amount(),plate,time(f.start()),time(f.end()),user(),time(System.currentTimeMillis()),f.requestId(),merchant).update();
        return code;
    }
    public List<Map<String,Object>> list(long p,boolean manage){
        long t=lock(p);
        return db.sql("""
            SELECT c.id,c.code,c.name,c.amount_cents AS amount,c.plate_no AS plate,c.status,c.starts_at AS starts,
              c.ends_at AS ends,c.issued_by AS issuer,c.issued_at AS issued,c.changed_by AS changer,c.changed_at AS changed,
              (SELECT m.name FROM park_coupon_merchant m WHERE m.tenant_id=c.tenant_id AND m.project_id=c.project_id AND m.id=c.merchant_id) AS merchantName,
              (SELECT a.state FROM park_coupon_record a WHERE a.active_coupon=c.id) AS locked,
              r.state,r.order_id AS orderId,r.discount_cents AS discount,r.operator_id AS operatorId,
              r.used_at AS applied,r.finished_at AS finished
            FROM park_coupon c LEFT JOIN park_coupon_record r ON r.coupon_id=c.id AND r.tenant_id=c.tenant_id AND r.project_id=c.project_id
            WHERE c.tenant_id=? AND c.project_id=? AND c.request_id IS NOT NULL AND (? OR c.issued_by=?)
            ORDER BY c.id DESC,r.id DESC
            """).params(t,p,manage,user()).query().listOfRows();
    }
    public boolean change(Change f){
        long p=f.projectId(),t=lock(p);
        if(!Set.of("ENABLED","DISABLED","REVOKED").contains(f.status())) throw CatalogErrors.invalid("无效状态");
        if(db.sql("""
            UPDATE park_coupon SET status=?,changed_by=?,changed_at=? WHERE tenant_id=? AND project_id=? AND id=?
            AND request_id IS NOT NULL AND status IN ('ENABLED','DISABLED')
            AND NOT EXISTS(SELECT 1 FROM park_coupon_record WHERE active_coupon=?)
            """).params(f.status(),user(),time(System.currentTimeMillis()),t,p,f.id(),f.id()).update()!=1)
            throw CatalogErrors.invalid("券已锁定、核销或撤销");
        db.sql("INSERT INTO park_coupon_audit(tenant_id,project_id,coupon_id,operator_id,action,created_at) VALUES(?,?,?,?,?,?)")
                .params(t,p,f.id(),user(),f.status(),time(System.currentTimeMillis())).update();
        return true;
    }
    private static final String AVAILABLE="""
        FROM park_coupon c WHERE tenant_id=? AND project_id=? AND status='ENABLED' AND starts_at<=? AND ends_at>?
          AND NOT EXISTS(SELECT 1 FROM park_coupon_record WHERE active_coupon=c.id)
        """;
    public List<Map<String,Object>> options(long p,String plate){
        long t=lock(p);
        var now=time(System.currentTimeMillis());
        return db.sql("SELECT name,code,amount_cents AS amount "+AVAILABLE+" AND plate_no=? ORDER BY ends_at")
                .params(t,p,now,now,plate).query().listOfRows();
    }
    public Quote preview(Use f){return quote(lock(f.projectId()),f);}
    private Quote quote(long t,Use f){
        long p=f.projectId();
        var amounts=db.sql("""
            SELECT o.original_cents,o.due_cents FROM park_order o
            JOIN park_session s ON s.tenant_id=o.tenant_id AND s.project_id=o.project_id AND s.id=o.session_id
            JOIN park_pass_record v ON v.session_id=s.id AND v.tenant_id=s.tenant_id AND v.project_id=s.project_id
              AND v.event_id=s.last_event_id AND v.lane_id=s.exit_lane_id AND v.device_id=s.exit_device_id
            WHERE o.tenant_id=? AND o.project_id=? AND o.id=? AND o.status='UNPAID' AND o.due_cents=?
              AND o.paid_cents=0 AND o.paid_at IS NULL AND o.plate_no=? AND s.plate_no=o.plate_no AND v.plate_no=o.plate_no
              AND s.status='PENDING_EXIT' AND s.command_id IS NULL AND s.vehicle_type='TEMPORARY'
              AND v.id=? AND v.historical=0 AND v.direction='EXIT' AND v.decision='PAYMENT_REQUIRED'
              AND NOT EXISTS(SELECT 1 FROM park_pass_record x WHERE x.tenant_id=v.tenant_id AND x.project_id=v.project_id
                  AND x.lane_id=v.lane_id AND x.historical=0 AND x.id>v.id)
              AND NOT EXISTS(SELECT 1 FROM park_coupon_record WHERE active_order=o.id)
            FOR UPDATE
            """).params(t,p,f.orderId(),f.due(),f.plate(),f.passageId())
                .query((rs,i)->new long[]{rs.getLong(1),rs.getLong(2)}).optional()
                .orElseThrow(()->CatalogErrors.invalid("仅限当前未付款临停车，订单已变化或已用券，请刷新"));
        ledger.requireNoTrade(t,p,f.orderId());
        var now=time(System.currentTimeMillis());
        return db.sql("SELECT id,amount_cents "+AVAILABLE+" AND code=? AND (plate_no IS NULL OR plate_no=?) FOR UPDATE")
            .params(t,p,now,now,f.code().strip().toUpperCase(Locale.ROOT),f.plate()).query((rs,i)->{
                long value=rs.getLong(2);
                long discount=rs.wasNull()?amounts[1]:Math.min(amounts[1],value);
                if(discount<=0) throw CatalogErrors.invalid("无可抵扣金额");
                return new Quote(amounts[0],discount,amounts[1]-discount,rs.getLong(1));
            }).optional().orElseThrow(()->CatalogErrors.invalid("券码无效、未启用、已使用、不在有效期内或车牌不符"));
    }
    public boolean apply(Use f){
        long p=f.projectId(),t=lock(p);
        if(db.sql("""
            SELECT r.state FROM park_coupon_record r JOIN park_coupon c ON c.id=r.coupon_id
            WHERE r.tenant_id=? AND r.project_id=? AND r.request_id=? AND r.order_id=? AND c.code=? AND r.operator_id=?
            """).params(t,p,f.requestId(),f.orderId(),f.code(),user()).query(String.class).optional()
            .filter(s->!"RELEASED".equals(s)).isPresent()) return true;
        var q=quote(t,f);
        db.sql("""
            INSERT INTO park_coupon_record(tenant_id,project_id,coupon_id,order_id,discount_cents,used_at,state,operator_id,active_order,active_coupon,request_id)
            VALUES(?,?,?,?,?,?,'RESERVED',?,?,?,?)
            """).params(t,p,q.ticket(),f.orderId(),q.discount(),time(System.currentTimeMillis()),user(),f.orderId(),q.ticket(),f.requestId()).update();
        if(db.sql("""
            UPDATE park_order SET due_cents=?,discount_cents=discount_cents+?
            WHERE tenant_id=? AND project_id=? AND id=? AND status='UNPAID' AND due_cents=?
            """).params(q.net(),q.discount(),t,p,f.orderId(),f.due()).update()!=1) throw CatalogErrors.invalid("订单金额已变化");
        return true;
    }
}
