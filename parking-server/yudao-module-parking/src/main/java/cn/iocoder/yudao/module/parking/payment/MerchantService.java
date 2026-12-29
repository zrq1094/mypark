package cn.iocoder.yudao.module.parking.payment;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional
public class MerchantService {
    private final ProjectAccess access;
    private final ParkingLedger ledger;
    private final JdbcClient db;
    private final PermissionApi permissions;

    public record Form(Long id,int revision,@Positive long projectId,@Positive long userId,
                       @NotBlank @Size(max=100) String name,@NotBlank @Size(max=60) String contact,
                       @NotNull @Size(max=32) String phone,@NotNull @Size(max=200) String address,
                       @NotNull @Pattern(regexp="PARTNER|SELF") String kind,boolean enabled,
                       @Min(0) @Max(100000000) long maxCents,boolean allowFree,@Min(0) int issueLimit,
                       @NotNull @Size(max=300) String remark){}
    public record Account(long id,String username,String nickname){}
    public record Profile(long id,String name,boolean enabled,long maxCents,boolean allowFree,int issueLimit,int issuedCount){}

    private long tenant(long p){
        var scope=access.current();
        scope.require(p);
        return scope.tenantId();
    }

    public List<Account> accounts(long p){
        long t=tenant(p);
        return db.sql("""
            SELECT u.id,u.username,u.nickname FROM system_users u JOIN park_user_project g
            ON g.user_id=u.id AND g.tenant_id=u.tenant_id AND g.deleted=0
            WHERE u.tenant_id=? AND g.project_id=? AND u.deleted=0 AND u.status=0 ORDER BY u.username
            """).params(t,p).query(Account.class).list().stream().filter(a->
                permissions.hasAnyPermissions(a.id(),"parking:merchant:issue")
                && permissions.hasAnyPermissions(a.id(),"parking:coupon:query")
                && !permissions.hasAnyPermissions(a.id(),"parking:coupon:manage","parking:merchant:manage","parking:coupon:issue")).toList();
    }

    public List<Map<String,Object>> list(long p){
        return db.sql("""
            SELECT m.id,m.name,m.contact_name AS contact,m.phone,m.address,m.kind,m.user_id AS userId,
                   m.enabled,m.max_cents AS maxCents,m.allow_free AS allowFree,m.issue_limit AS issueLimit,
                   m.issued_count AS issuedCount,m.remark,m.revision,u.username
            FROM park_coupon_merchant m LEFT JOIN system_users u ON u.tenant_id=m.tenant_id AND u.id=m.user_id AND u.deleted=0
            WHERE m.tenant_id=? AND m.project_id=? ORDER BY m.id DESC
            """).params(tenant(p),p).query().listOfRows();
    }

    public Optional<Profile> mine(long p){
        return db.sql("""
            SELECT id,name,enabled,max_cents,allow_free,issue_limit,issued_count FROM park_coupon_merchant
            WHERE tenant_id=? AND project_id=? AND user_id=?
            """).params(tenant(p),p,SecurityFrameworkUtils.getLoginUserId()).query(Profile.class).optional();
    }

    public boolean save(Form f){
        long p=f.projectId(),t=tenant(p);
        ledger.lockProject(t,p).orElseThrow(CatalogErrors::notFound);
        if(f.maxCents()==0 && !f.allowFree()) throw CatalogErrors.invalid("至少选择一种可发券类型");
        if((f.id()==null || f.enabled()) && accounts(p).stream().noneMatch(a->a.id()==f.userId()))
            throw CatalogErrors.invalid("请选择本车场已授权的商家账号");
        var user=SecurityFrameworkUtils.getLoginUserId();
        var now=ParkingLedger.utc(Instant.now());
        if(f.id()==null){
            if(!db.sql("SELECT id FROM park_coupon_merchant WHERE tenant_id=? AND project_id=? AND (name=? OR user_id=?) FOR UPDATE")
                    .params(t,p,f.name().strip(),f.userId()).query(Long.class).list().isEmpty())
                throw CatalogErrors.invalid("该车场商家名称或账号已登记");
            return db.sql("""
                INSERT INTO park_coupon_merchant(tenant_id,project_id,user_id,name,contact_name,phone,address,kind,enabled,
                    max_cents,allow_free,issue_limit,remark,updated_by,updated_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """).params(t,p,f.userId(),f.name().strip(),f.contact().strip(),f.phone(),f.address(),f.kind(),f.enabled(),
                    f.maxCents(),f.allowFree(),f.issueLimit(),f.remark(),user,now).update()==1;
        }
        if(db.sql("""
            UPDATE park_coupon_merchant SET contact_name=?,phone=?,address=?,kind=?,enabled=?,max_cents=?,allow_free=?,
                issue_limit=?,remark=?,updated_by=?,updated_at=?,revision=revision+1
            WHERE tenant_id=? AND project_id=? AND id=? AND name=? AND user_id=? AND revision=?
            """).params(f.contact().strip(),f.phone(),f.address(),f.kind(),f.enabled(),f.maxCents(),f.allowFree(),f.issueLimit(),
                f.remark(),user,now,t,p,f.id(),f.name(),f.userId(),f.revision()).update()!=1)
            throw CatalogErrors.invalid("商家资料已变化，名称和绑定账号不可修改，请刷新");
        return true;
    }
}
