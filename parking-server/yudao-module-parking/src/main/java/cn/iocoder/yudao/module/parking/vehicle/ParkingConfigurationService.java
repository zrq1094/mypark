package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.billing.BillingEngine;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import cn.iocoder.yudao.module.parking.billing.FeeRule;
import java.util.Locale;
import java.util.List;
import java.util.HashMap;
import jakarta.validation.constraints.*;
import java.util.Map;
import java.util.Set;

import static cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.utc;

@Service
@RequiredArgsConstructor
public class ParkingConfigurationService {
    private final ProjectAccess access;
    private final ParkingLedger ledger;
    private final BillingEngine engine;
    private final JdbcClient jdbc;
    private final VehicleTypeService types;
    private final MonthlyRateService rates;

    @Transactional
    public long saveVehicle(Long id, long project, String plate, String kind, Long typeId, boolean enabled, String remark) {
        Map<String, Object> scope = writable(project);
        if (typeId != null) {
            kind = types.lockCategory((Long) scope.get("tenant"), typeId);
        }
        if (!Set.of("FREE", "VIP", "BLACKLIST").contains(kind)) {
            throw CatalogErrors.invalid("请选择有效车辆类型");
        }
        try {
            if (id == null) {
                var key = new GeneratedKeyHolder();
                jdbc.sql("""
                        INSERT INTO park_vehicle (tenant_id,project_id,plate_no,vehicle_type,vehicle_type_id,enabled,remark)
                        VALUES (:tenant,:project,:plate,:kind,:typeId,:enabled,:remark)
                        """).params(scope).param("plate", plate(plate)).param("kind", kind).param("typeId", typeId)
                        .param("enabled", enabled).param("remark", remark).update(key, "id");
                return key.getKey().longValue();
            }
            int count = jdbc.sql("""
                    UPDATE park_vehicle SET vehicle_type=:kind,vehicle_type_id=:typeId,enabled=:enabled,remark=:remark
                    WHERE tenant_id=:tenant AND project_id=:project AND id=:id AND plate_no=:plate
                      AND vehicle_type IN ('FREE','VIP','BLACKLIST')
                    """).params(scope).param("id", id).param("plate", plate(plate)).param("kind", kind).param("typeId", typeId)
                    .param("enabled", enabled).param("remark", remark).update();
            if (count == 0) {
                throw CatalogErrors.notFound();
            }
            return id;
        } catch (DuplicateKeyException exception) {
            throw CatalogErrors.invalid("该项目已登记这辆车");
        }
    }

    public record MonthlyArea(long id,String name,boolean enabled) {}

    public List<MonthlyArea> monthlyAreas(long project) {
        var scope=access.current();
        scope.require(project);
        return jdbc.sql("SELECT id,name,enabled FROM park_area WHERE tenant_id=? AND project_id=? AND deleted=0 ORDER BY name,id")
                .params(scope.tenantId(),project).query(MonthlyArea.class).list();
    }

    public record MonthlyForm(@Positive Long id, @Positive long projectId,
            @NotEmpty @Size(max=20) List<@NotNull @Pattern(regexp="[\\p{L}\\p{N}-]{2,24}") String> plates,
            @NotNull Instant startsAt, @NotNull Instant endsAt, @NotNull @Positive Long vehicleTypeId,
            @Size(max=64) String spaceNo, @Size(max=100) String spaceName, @Min(1) @Max(99999) int spaceCount,
            @Size(max=64) String ownerName, @Pattern(regexp="(?:[+0-9 ()-]{5,24})?") String mobile,
            @Size(max=255) String address, @NotNull @Min(0) @Max(99999999999L) Long dueCents,
            @Min(0) @Max(99999999999L) long paidCents, @Size(max=240) String remark, @NotNull(message="请选择收费套餐") Integer packageMonths, @Min(0) int revision,
            @Size(max=500) List<@NotNull @Positive Long> areaIds,
            @Size(max=20) List<@NotNull @Size(max=100) String> plateNotes) {}

    private String ownerNumber(Map<String,Object> args) {
        for (int i=0;i<32;i++) {
            String no=Integer.toString(java.util.concurrent.ThreadLocalRandom.current().nextInt(10000000,100000000));
            if (jdbc.sql("SELECT id FROM park_month_card WHERE tenant_id=:tenant AND project_id=:project AND owner_no=:no FOR UPDATE")
                    .params(args).param("no",no).query(Long.class).optional().isEmpty()) return no;
        }
        throw CatalogErrors.invalid("车主编号分配失败，请重试");
    }

    @Transactional
    public long saveMonthly(MonthlyForm form, boolean update) {
        var args = new HashMap<>(writable(form.projectId()));
        if (update != (form.id() != null)) throw CatalogErrors.invalid("月租编号不正确");
        if (form.endsAt().toEpochMilli() <= form.startsAt().toEpochMilli()) {
            throw CatalogErrors.invalid("结束时间应晚于开始时间");
        }
        var plates = form.plates().stream().map(this::plate).distinct().toList();
        if (plates.size() != form.plates().size() || plates.stream().anyMatch(p -> p.length() > 24)) {
            throw CatalogErrors.invalid("车牌重复或长度超限");
        }
        if (!"MONTHLY".equals(types.lockCategory((Long) args.get("tenant"), form.vehicleTypeId())))
            throw CatalogErrors.invalid("请选择月租车辆类型");
        rates.verify((Long) args.get("tenant"),form);
        args.put("revision",form.revision());
        args.put("months",form.packageMonths());
        args.put("id", update ? form.id() : 0L);
        args.put("start", utc(form.startsAt()));
        args.put("end", utc(form.endsAt()));
        conflictingPlate((Long) args.get("tenant"),form,plates).ifPresent(number -> {
            throw CatalogErrors.invalid(number + " 已有重叠的月租有效期");
        });
        args.put("plate",String.join(",",plates));
        args.put("type",form.vehicleTypeId());
        args.put("spaceNo",text(form.spaceNo()));
        args.put("spaceName",text(form.spaceName()));
        args.put("spaces",form.spaceCount());
        args.put("owner",text(form.ownerName()));
        args.put("mobile",text(form.mobile()));
        args.put("address",text(form.address()));
        args.put("due",form.dueCents());
        args.put("paid",form.paidCents());
        args.put("remark",text(form.remark()));
        var areas=form.areaIds();
        if (areas!=null && !areas.isEmpty()) {
            var valid=jdbc.sql("SELECT id FROM park_area WHERE tenant_id=:tenant AND project_id=:project AND enabled=1 AND deleted=0 AND id IN (:areas) FOR UPDATE")
                    .params(args).param("areas",areas).query(Long.class).list();
            if (valid.size()!=areas.size()) throw CatalogErrors.invalid("停车区域重复、已停用或不属于当前项目");
        }
        if (form.plateNotes()!=null && form.plateNotes().size()!=plates.size())
            throw CatalogErrors.invalid("车辆备注与车牌不匹配");
        args.put("areasCsv",areas==null?null:String.join(",",areas.stream().map(String::valueOf).toList()));
        try {
            args.put("notes",form.plateNotes()==null?null:new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(form.plateNotes()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw CatalogErrors.invalid("车辆备注格式不正确");
        }
        long id;
        if (update) {
            id = form.id();
            int count = jdbc.sql("""
                    UPDATE park_month_card SET plate_no=:plate,area_ids=COALESCE(:areasCsv,area_ids),plate_notes=:notes,
                      renewal_start=CASE WHEN :months=0 AND (starts_at<>:start OR ends_at<>:end)
                        THEN NULL ELSE renewal_start END,
                      starts_at=:start,ends_at=:end,vehicle_type_id=:type,
                      space_no=:spaceNo,space_name=:spaceName,space_count=:spaces,owner_name=:owner,mobile=:mobile,
                      address=:address,due_cents=:due,paid_cents=:paid,remark=:remark,package_months=:months,revision=revision+1
                    WHERE tenant_id=:tenant AND project_id=:project AND id=:id AND deleted=0 AND revision=:revision
                    """).params(args).update();
            if (count == 0) throw CatalogErrors.invalid("月租已变化，请刷新后重试");
            jdbc.sql("DELETE FROM park_month_plate WHERE tenant_id=:tenant AND project_id=:project AND card_id=:id")
                    .params(args).update();
        } else {
            args.put("ownerNo",ownerNumber(args));
            var key = new GeneratedKeyHolder();
            jdbc.sql("""
                    INSERT INTO park_month_card(owner_no,area_ids,plate_notes,tenant_id,project_id,plate_no,starts_at,ends_at,vehicle_type_id,
                      space_no,space_name,space_count,owner_name,mobile,address,due_cents,paid_cents,remark,package_months)
                    VALUES (:ownerNo,:areasCsv,:notes,:tenant,:project,:plate,:start,:end,:type,:spaceNo,:spaceName,:spaces,:owner,
                      :mobile,:address,:due,:paid,:remark,:months)
                    """).params(args).update(key,"id");
            id = key.getKey().longValue();
        }
        for (String plate : plates) {
            jdbc.sql("""
                    INSERT INTO park_month_plate(tenant_id,project_id,card_id,plate_no)
                    VALUES (:tenant,:project,:card,:number)
                    """).params(args).param("card",id).param("number",plate).update();
        }
        return id;
    }

    java.util.Optional<String> conflictingPlate(long tenant, MonthlyForm form, List<String> plates) {
        return jdbc.sql("""
                SELECT plate_no FROM park_month_access WHERE tenant_id=:tenant AND project_id=:project
                  AND id<>:id AND enabled=1 AND plate_no IN (:plates) AND starts_at<:end AND ends_at>:start LIMIT 1
                """).param("tenant",tenant).param("project",form.projectId()).param("id",form.id()==null ? 0L : form.id())
                .param("plates",plates).param("start",utc(form.startsAt())).param("end",utc(form.endsAt()))
                .query(String.class).optional();
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }

    @Transactional
    public void deleteMonthly(long project, long id) {
        var scope = writable(project);
        if (jdbc.sql("""
                UPDATE park_month_card SET deleted=1,enabled=0
                WHERE tenant_id=:tenant AND project_id=:project AND id=:id AND deleted=0
                """).params(scope).param("id",id).update() == 0) throw CatalogErrors.notFound();
    }

    @Transactional
    public long grantFree(long project, String plate, Instant start, Instant end) {
        var scope = writable(project);
        if (!end.isAfter(start)) {
            throw CatalogErrors.invalid("结束时间应晚于开始时间");
        }
        var key = new GeneratedKeyHolder();
        String sql = """
                INSERT INTO park_vehicle_auth(tenant_id,project_id,plate_no,authorization_type,starts_at,ends_at)
                VALUES (:tenant,:project,:plate,'FREE',:start,:end)
                """;
        jdbc.sql(sql).params(scope).param("plate", plate(plate)).param("start", utc(start)).param("end", utc(end))
                .update(key, "id");
        return key.getKey().longValue();
    }

    @Transactional
    public long createRule(long project, String name, Instant effectiveAt, long free, boolean deduct, long first,
                           long later, long maximum, long grace, String mode, List<FeeRule.Rate> rates) {
        var scope = writable(project);
        long ruleId = jdbc.sql("SELECT id FROM park_fee_rule WHERE tenant_id=:tenant AND project_id=:project AND name=:name")
                .params(scope).param("name", name).query(Long.class).optional().orElseGet(() -> {
                    var key = new GeneratedKeyHolder();
                    jdbc.sql("INSERT INTO park_fee_rule(tenant_id,project_id,name) VALUES (:tenant,:project,:name)")
                            .params(scope).param("name", name).update(key, "id");
                    return key.getKey().longValue();
                });
        var key = new GeneratedKeyHolder();
        int version = jdbc.sql("SELECT COALESCE(MAX(version_number),0)+1 FROM park_fee_rule_version WHERE rule_id=:id")
                .param("id", ruleId).query(Integer.class).single();
        jdbc.sql("""
                INSERT INTO park_fee_rule_version(tenant_id,project_id,rule_id,version_number,effective_at,free_seconds,
                           deduct_free,first_hour_cents,later_hour_cents,max_cents,grace_seconds,billing_mode,rate_json,billing_zone)
                VALUES (:tenant,:project,:rule,:version,:effective,:free,:deduct,:first,:later,:maximum,:grace,:mode,:rates,
                        (SELECT timezone FROM park_project WHERE tenant_id=:tenant AND id=:project))
                """).params(scope).param("rule", ruleId).param("version", version).param("effective", utc(effectiveAt))
                .param("free", free).param("deduct", deduct).param("first", first).param("later", later)
                .param("maximum", maximum).param("grace", grace)
                .param("mode", mode == null ? "LEGACY" : mode)
                .param("rates", "PERIODS".equals(mode) ? cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(rates) : null).update(key, "id");
        return key.getKey().longValue();
    }

    public BillingEngine.Quote calculate(long project, Long ruleId, Instant entry, Instant cutoff, long paid,
                                         long discount, boolean exempt) {
        ProjectAccess.Scope scope = access.current();
        scope.require(project);
        var rule = ruleId == null ? ledger.currentRule(scope.tenantId(), project, entry)
                : ledger.rule(scope.tenantId(), project, ruleId);
        try {
            return engine.quote(rule.orElseThrow(() -> CatalogErrors.invalid("项目没有匹配的收费规则版本")),
                    entry, cutoff, paid, discount, exempt);
        } catch (IllegalArgumentException | ArithmeticException exception) {
            throw CatalogErrors.invalid("计费时间或金额不正确");
        }
    }

    private Map<String, Object> writable(long project) {
        var scope = access.current();
        scope.require(project);
        ledger.lockProject(scope.tenantId(), project).orElseThrow(CatalogErrors::notFound);
        return Map.of("tenant", scope.tenantId(), "project", project);
    }

    private String plate(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }
}
