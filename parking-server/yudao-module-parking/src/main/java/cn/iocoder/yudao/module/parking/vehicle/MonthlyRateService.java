package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.vehicle.ParkingConfigurationService.MonthlyForm;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

@Service
@RequiredArgsConstructor
public class MonthlyRateService {
    private final ProjectAccess access;
    private final JdbcClient jdbc;
    private final ParkingLedger ledger;
    private final VehicleTypeService types;
    private static final long MAX = 99999999999L;

    public record Rate(long vehicleTypeId,String name,Long monthCents,Long quarterCents,Long halfYearCents,Long yearCents) {}
    public record Prices(@Positive long projectId,@Positive long vehicleTypeId,
                         @Min(0) @Max(MAX) Long monthCents,@Min(0) @Max(MAX) Long quarterCents,
                         @Min(0) @Max(MAX) Long halfYearCents,@Min(0) @Max(MAX) Long yearCents) {}
    public record Selection(@Positive long projectId,@Positive long vehicleTypeId,@Positive int months,
                            @Min(1) @Max(99999) int spaceCount,@NotNull Instant startsAt) {}
    public record Quote(Long unitCents,long dueCents,long endsAtMillis) {}

    // Zero identifies a manually priced term. Null is reserved for unassigned legacy cards.
    static final int CUSTOM = 0;

    static Quote custom(Instant start, Instant end, Long due) {
        if (end==null || end.toEpochMilli()<=start.toEpochMilli())
            throw CatalogErrors.invalid("自定义到期时间应晚于本期起算时间");
        if (due==null || due<0 || due>MAX) throw CatalogErrors.invalid("请填写有效的整笔应付金额");
        return new Quote(null,due,end.toEpochMilli());
    }

    private long tenant(long project) {
        var scope = access.current();
        scope.require(project);
        return scope.tenantId();
    }

    public List<Rate> list(long project) {
        return jdbc.sql("""
                SELECT t.id AS vehicle_type_id,t.name,r.month_cents,r.quarter_cents,r.half_year_cents,r.year_cents
                FROM park_vehicle_type t JOIN park_project p ON p.tenant_id=t.tenant_id AND p.id=? AND p.deleted=0
                LEFT JOIN park_month_rate r ON r.tenant_id=t.tenant_id AND r.project_id=p.id AND r.vehicle_type_id=t.id
                WHERE t.tenant_id=? AND t.deleted=0 AND t.category='MONTHLY' ORDER BY t.id
                """).params(project,tenant(project)).query(Rate.class).list();
    }

    @Transactional
    public void save(Prices prices) {
        long project = prices.projectId();
        long tenant = tenant(project);
        ledger.lockProject(tenant,project).orElseThrow(CatalogErrors::notFound);
        if (!"MONTHLY".equals(types.lockCategory(tenant,prices.vehicleTypeId()))) {
            throw CatalogErrors.invalid("请选择月租车分类下的车辆类型");
        }
        jdbc.sql("DELETE FROM park_month_rate WHERE tenant_id=? AND project_id=? AND vehicle_type_id=?")
                .params(tenant,project,prices.vehicleTypeId()).update();
        if (prices.monthCents()==null && prices.quarterCents()==null && prices.halfYearCents()==null && prices.yearCents()==null) return;
        jdbc.sql("""
                INSERT INTO park_month_rate(tenant_id,project_id,vehicle_type_id,month_cents,quarter_cents,half_year_cents,year_cents)
                VALUES (?,?,?,?,?,?,?)
                """).params(tenant,project,prices.vehicleTypeId(),prices.monthCents(),prices.quarterCents(),
                        prices.halfYearCents(),prices.yearCents()).update();
    }

    public Quote quote(Selection selection) {
        return calculate(tenant(selection.projectId()),selection,false);
    }

    Quote calculate(long tenant, Selection s, boolean lock) {
        String column = switch (s.months()) {
            case 1 -> "month_cents";
            case 3 -> "quarter_cents";
            case 6 -> "half_year_cents";
            case 12 -> "year_cents";
            default -> throw CatalogErrors.invalid("套餐仅支持月、季、半年、年");
        };
        String sql = """
                SELECT r.%s AS price,p.timezone FROM park_month_rate r
                JOIN park_project p ON p.tenant_id=r.tenant_id AND p.id=r.project_id AND p.deleted=0 AND p.enabled=1
                WHERE r.tenant_id=? AND r.project_id=? AND r.vehicle_type_id=? AND r.%s IS NOT NULL
                """.formatted(column,column);
        return jdbc.sql(sql+(lock ? " FOR UPDATE" : "")).params(tenant,s.projectId(),s.vehicleTypeId()).query((rs,i) -> {
            long unit = rs.getLong("price");
            long due = unit*s.spaceCount();
            if (due>MAX) throw CatalogErrors.invalid("应付金额超出上限");
            var end = s.startsAt().atZone(ZoneId.of(rs.getString("timezone"))).plusMonths(s.months()).toInstant();
            return new Quote(unit,due,end.toEpochMilli());
        }).optional().orElseThrow(() -> CatalogErrors.invalid("该停车场和车辆类型未设置此套餐，请重新选择"));
    }

    private record Terms(java.time.LocalDateTime startsAt, java.time.LocalDateTime endsAt,
                         java.time.LocalDateTime renewalStart, Integer packageMonths, long dueCents,
                         Long vehicleTypeId, int spaceCount) {}

    void verify(long tenant, MonthlyForm form) {
        if (form.packageMonths()==null) throw CatalogErrors.invalid("请选择收费套餐");
        Instant base = form.startsAt();
        boolean binding = false;
        if (form.id()!=null) {
            var old = jdbc.sql("""
                    SELECT starts_at,ends_at,renewal_start,package_months,due_cents,vehicle_type_id,space_count
                    FROM park_month_card WHERE tenant_id=? AND project_id=? AND id=? AND deleted=0 AND revision=? FOR UPDATE
                    """).params(tenant,form.projectId(),form.id(),form.revision()).query(Terms.class).optional()
                    .orElseThrow(() -> CatalogErrors.invalid("月租已变化，请刷新后重试"));
            boolean sameStart = old.startsAt().equals(ParkingLedger.utc(form.startsAt()));
            boolean samePeriod = sameStart && old.endsAt().equals(ParkingLedger.utc(form.endsAt()));
            if (samePeriod && old.dueCents()==form.dueCents() && form.vehicleTypeId().equals(old.vehicleTypeId())
                    && old.spaceCount()==form.spaceCount() && form.packageMonths().equals(old.packageMonths())) return;
            // Assign the first package on a legacy card without replacing the existing entitlement.
            binding = old.packageMonths()==null && samePeriod && old.dueCents()==form.dueCents()
                    && old.spaceCount()==form.spaceCount();
            if (old.renewalStart()!=null && form.packageMonths()!=CUSTOM) {
                if (!sameStart) throw CatalogErrors.invalid("续费后不可调整原始开始时间");
                base = old.renewalStart().toInstant(java.time.ZoneOffset.UTC);
            }
        }
        if (form.packageMonths()==CUSTOM) {
            custom(base,form.endsAt(),form.dueCents());
            return;
        }
        var quote = calculate(tenant,new Selection(form.projectId(),form.vehicleTypeId(),form.packageMonths(),
                form.spaceCount(),base),true);
        if (!binding && (quote.dueCents()!=form.dueCents() || quote.endsAtMillis()!=form.endsAt().toEpochMilli())) {
            throw CatalogErrors.invalid("套餐价格或有效期已变化，请重新选择套餐");
        }
    }
}
