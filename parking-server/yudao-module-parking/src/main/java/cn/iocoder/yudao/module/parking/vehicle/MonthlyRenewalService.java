package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.temporal.ChronoUnit;
import static cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.utc;

@Service
@RequiredArgsConstructor
public class MonthlyRenewalService {
    private final ProjectAccess access;
    private final ParkingLedger ledger;
    private final MonthlyRateService rates;
    private final JdbcClient jdbc;

    public record Request(@Positive long projectId, @Positive long id, @NotNull @Min(0) Integer revision,
                          @NotNull @Min(0) Integer months, @Min(0) @Max(99999999999L) Long dueCents,
                          @Min(0) @Max(99999999999L) Long paidCents, Instant customEnd, Instant customStart,
                          @Pattern(regexp="CASH|WECHAT|ALIPAY|RCB") String paymentMethod) {
        public Request(long projectId,long id,Integer revision,Integer months,Long dueCents,
                       Long paidCents,Instant customEnd,Instant customStart) {
            this(projectId,id,revision,months,dueCents,paidCents,customEnd,customStart,null);
        }
    }
    public record Result(long originalEndMillis,long startsAtMillis,long endsAtMillis,
                         Long unitCents,long dueCents,boolean expired) {}
    private record Card(Long vehicleTypeId, int spaceCount, LocalDateTime startsAt, LocalDateTime endsAt) {}

    public Result preview(Request request) {
        return process(request,null);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result renew(Request request, long operator) {
        if (request.dueCents()==null || request.paidCents()==null) throw CatalogErrors.invalid("请核对本次应付及支付金额");
        return process(request,operator);
    }

    private Result process(Request r, Long operator) {
        var scope = access.current();
        long tenant = scope.tenantId(), project = r.projectId();
        scope.require(project);
        boolean save = operator!=null;
        if (save) ledger.lockProject(tenant,project).orElseThrow(CatalogErrors::notFound);
        var card = jdbc.sql("""
                SELECT c.vehicle_type_id,c.space_count,c.starts_at,c.ends_at FROM park_month_card c
                WHERE c.tenant_id=? AND c.project_id=? AND c.id=? AND c.revision=? AND c.deleted=0 AND c.enabled=1
                """ + (save ? " FOR UPDATE" : "")).params(tenant,project,r.id(),r.revision()).query(Card.class)
                .optional().orElseThrow(() -> CatalogErrors.invalid("月租已变更或停用，请刷新列表后重试"));
        if (card.vehicleTypeId()==null || jdbc.sql("""
                SELECT id FROM park_vehicle_type WHERE tenant_id=? AND id=? AND category='MONTHLY' AND deleted=0
                """).params(tenant,card.vehicleTypeId()).query(Long.class).optional().isEmpty())
            throw CatalogErrors.invalid("请先编辑月租，选择月租车辆类型");
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant original = card.endsAt().toInstant(ZoneOffset.UTC);
        boolean expired = !original.isAfter(now);
        boolean override = r.months()==MonthlyRateService.CUSTOM && r.customStart()!=null;
        Instant start = override ? r.customStart().truncatedTo(ChronoUnit.MILLIS) : (expired ? now : original);
        var price = r.months()==MonthlyRateService.CUSTOM
                ? MonthlyRateService.custom(start,r.customEnd(),r.dueCents())
                : rates.calculate(tenant,new MonthlyRateService.Selection(project,card.vehicleTypeId(),
                r.months(),card.spaceCount(),start),save);
        var end = utc(Instant.ofEpochMilli(price.endsAtMillis()));
        var result = new Result(original.toEpochMilli(),start.toEpochMilli(),price.endsAtMillis(),
                price.unitCents(),price.dueCents(),expired);
        var conflict = jdbc.sql("""
                SELECT a.plate_no FROM park_month_plate p JOIN park_month_access a
                  ON a.tenant_id=p.tenant_id AND a.project_id=p.project_id AND a.plate_no=p.plate_no
                WHERE p.tenant_id=? AND p.project_id=? AND p.card_id=? AND a.id<>p.card_id AND a.enabled=1
                  AND a.starts_at<? AND a.ends_at>? LIMIT 1
                """).params(tenant,project,r.id(),end,utc(start)).query(String.class).optional();
        if (conflict.isPresent()) throw CatalogErrors.invalid(conflict.get()+" 与其他月租有效期重叠");
        if (!save) return result;
        if (r.dueCents()!=price.dueCents()) throw CatalogErrors.invalid("套餐价格已改变，请重新选择套餐");
        jdbc.sql("""
                INSERT INTO park_month_renewal(tenant_id,project_id,card_id,card_revision,plate_no,vehicle_type_id,
                  space_count,previous_start,previous_end,previous_months,previous_due,previous_paid,
                  starts_at,ends_at,package_months,unit_cents,due_cents,paid_cents,operator_id,created_at,payment_method)
                SELECT tenant_id,project_id,id,revision,plate_no,vehicle_type_id,space_count,starts_at,ends_at,
                  package_months,due_cents,paid_cents,?,?,?,?,?,?,?,?,?
                FROM park_month_card WHERE tenant_id=? AND project_id=? AND id=? AND revision=?
                """).params(utc(start),end,r.months(),price.unitCents(),price.dueCents(),r.paidCents(),operator,
                        utc(now),r.paidCents()>0 ? r.paymentMethod() : null,tenant,project,r.id(),r.revision()).update();
        int changed = jdbc.sql("""
                UPDATE park_month_card SET starts_at=?,renewal_start=?,ends_at=?,package_months=?,due_cents=?,
                  paid_cents=?,revision=revision+1 WHERE tenant_id=? AND project_id=? AND id=? AND revision=?
                """).params((override || expired) ? utc(start) : card.startsAt(),utc(start),end,r.months(),price.dueCents(),
                        r.paidCents(),tenant,project,r.id(),r.revision()).update();
        if (changed!=1) throw CatalogErrors.invalid("月租已变化，请刷新后重试");
        return result;
    }
}
