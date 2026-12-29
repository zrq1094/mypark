package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class VehicleTypeService {
    private final ProjectAccess access;
    private final JdbcClient jdbc;

    public record Category(String key, String label, List<Integer> codes) {}
    public static final List<Category> CATEGORIES = List.of(
            new Category("TEMPORARY", "临时车", List.of(3651, 3650, 3649, 3648)),
            new Category("MONTHLY", "月租车", List.of(3652, 3653, 3654, 3655, 3661, 3662, 3663, 3664)),
            new Category("FREE", "免费车", List.of(3656)),
            new Category("STORED", "储值车", List.of(3657)),
            new Category("VISITOR", "访客车", List.of(3658)),
            new Category("OVERTIME", "超时收费", List.of(3660)));

    public record Binding(@Positive long projectId, @Positive Long ruleId) {}
    public record Rate(long projectId, String parkName, Long ruleId, String ruleName) {}
    public record Linked(long projectId, long typeId, long ruleId) {}
    public record RateOptions(List<Rate> rates, List<Linked> bindings) {}
    public record Item(long id, String name, String category, int typeCode, String displayName, String entryVoice, String exitVoice) {}
    public record Form(Long id, @NotBlank @Size(max=64) String name, @NotBlank String category,
                       @NotNull Integer typeCode, @Size(max=32) String displayName,
                       @Size(max=16) String entryVoice, @Size(max=16) String exitVoice, List<@NotNull @Valid Binding> bindings) {}
    public record Options(List<Category> categories, List<Item> items) {}

    public Options list() {
        return new Options(CATEGORIES, jdbc.sql("""
                SELECT id,name,category,type_code,display_name,entry_voice,exit_voice FROM park_vehicle_type
                WHERE tenant_id=? AND deleted=0 ORDER BY id DESC
                """).param(access.current().tenantId()).query(Item.class).list());
    }

    static void validate(Form form) {
        if (CATEGORIES.stream().noneMatch(c -> c.key().equals(form.category()) && c.codes().contains(form.typeCode()))) {
            throw CatalogErrors.invalid("分类代码与车牌分类不匹配");
        }
    }

    public RateOptions feeOptions() {
        var scope = access.current();
        var rates = jdbc.sql("""
                SELECT p.id AS project_id,p.name AS park_name,r.id AS rule_id,r.name AS rule_name
                  FROM park_project p LEFT JOIN park_fee_rule r
                    ON r.project_id=p.id AND r.tenant_id=p.tenant_id AND r.enabled=1
                 WHERE p.tenant_id=? AND p.deleted=0 ORDER BY p.id,r.name
                """).param(scope.tenantId()).query(Rate.class).list().stream()
                .filter(r -> scope.unrestricted() || scope.projectIds().contains(r.projectId())).toList();
        var links = jdbc.sql("""
                SELECT project_id,vehicle_type_id AS type_id,rule_id FROM park_vehicle_type_fee WHERE tenant_id=?
                """).param(scope.tenantId()).query(Linked.class).list().stream()
                .filter(r -> scope.unrestricted() || scope.projectIds().contains(r.projectId())).toList();
        return new RateOptions(rates, links);
    }

    private void bind(long id, List<Binding> bindings) {
        if (bindings == null || bindings.isEmpty()) return;
        var scope = access.current();
        var seen = new java.util.HashSet<Long>();
        for (Binding link : bindings) {
            scope.require(link.projectId());
            if (!seen.add(link.projectId())) throw CatalogErrors.invalid("同一车场只能选择一条收费规则");
            if (link.ruleId() == null) {
                jdbc.sql("DELETE FROM park_vehicle_type_fee WHERE tenant_id=? AND project_id=? AND vehicle_type_id=?")
                        .params(scope.tenantId(),link.projectId(),id).update();
                continue;
            }
            if (jdbc.sql("""
                    SELECT r.id FROM park_fee_rule r JOIN park_project p ON p.id=r.project_id AND p.tenant_id=r.tenant_id
                    WHERE r.tenant_id=? AND r.project_id=? AND r.id=? AND r.enabled=1 AND p.deleted=0
                    """).params(scope.tenantId(),link.projectId(),link.ruleId()).query(Long.class).optional().isEmpty()) {
                throw CatalogErrors.invalid("请选择该车场已启用的收费规则");
            }
            jdbc.sql("""
                    INSERT INTO park_vehicle_type_fee(tenant_id,project_id,vehicle_type_id,rule_id)
                    VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE rule_id=?
                    """).params(scope.tenantId(),link.projectId(),id,link.ruleId(),link.ruleId()).update();
        }
    }

    @Transactional
    public long save(Form form, boolean update) {
        long tenant = access.current().tenantId();
        validate(form);
        String display = Objects.toString(form.displayName(), "").trim();
        String entry = Objects.toString(form.entryVoice(), "").strip();
        String exit = Objects.toString(form.exitVoice(), "").strip();
        var gbk = java.nio.charset.Charset.forName("GBK");
        for (String text : List.of(display, entry, exit)) {
            if (!gbk.newEncoder().canEncode(text) || text.chars().anyMatch(Character::isISOControl)
                    || text.contains("[") || text.contains("]"))
                throw CatalogErrors.invalid("屏显和语音仅支持 GBK 可显示文字，请去掉表情、方括号和控制字符");
            if (text.getBytes(gbk).length > 32)
                throw CatalogErrors.invalid("屏显名称最多 32 字节（16 个汉字）");
        }
        try {
            if (!update) {
                var keys = new GeneratedKeyHolder();
                jdbc.sql("""
                        INSERT INTO park_vehicle_type(tenant_id,name,category,type_code,display_name,entry_voice,exit_voice)
                        VALUES (?,?,?,?,?,?,?)
                        """).params(tenant, form.name().trim(), form.category(), form.typeCode(), display, entry, exit)
                        .update(keys, "id");
                long id = keys.getKey().longValue();
                bind(id, form.bindings());
                return id;
            }
            String category = lockCategory(tenant, form.id());
            if (!category.equals(form.category())) checkUnused(tenant, form.id());
            jdbc.sql("""
                    UPDATE park_vehicle_type SET name=?,category=?,type_code=?,display_name=?,
                        entry_voice=COALESCE(?,entry_voice),exit_voice=COALESCE(?,exit_voice)
                    WHERE tenant_id=? AND id=? AND deleted=0
                    """).params(form.name().trim(), form.category(), form.typeCode(), display,
                    form.entryVoice()==null ? null : entry, form.exitVoice()==null ? null : exit, tenant, form.id()).update();
            bind(form.id(), form.bindings());
            return form.id();
        } catch (DuplicateKeyException ex) {
            throw CatalogErrors.invalid("车辆类型名称已存在");
        }
    }

    String lockCategory(long tenant, Long id) {
        if (id == null) throw CatalogErrors.invalid("请选择车辆类型");
        return jdbc.sql("SELECT category FROM park_vehicle_type WHERE tenant_id=? AND id=? AND deleted=0 FOR UPDATE")
                .params(tenant, id).query(String.class).optional().orElseThrow(CatalogErrors::notFound);
    }

    private void checkUnused(long tenant, long id) {
        if (!jdbc.sql("""
                SELECT r.lane_id FROM park_lane_gate_rule r JOIN park_lane l ON l.id=r.lane_id
                AND l.tenant_id=r.tenant_id AND l.project_id=r.project_id
                WHERE r.tenant_id=? AND r.vehicle_type_id=? AND l.deleted=0 LIMIT 1
                """).params(tenant,id).query(Long.class).list().isEmpty()) {
            throw CatalogErrors.invalid("车道开闸设置正在使用此类型，请先恢复为自动放行");
        }
        if (jdbc.sql("SELECT project_id FROM park_month_rate WHERE tenant_id=? AND vehicle_type_id=? LIMIT 1 FOR UPDATE")
                .params(tenant,id).query(Long.class).optional().isPresent()) {
            throw CatalogErrors.invalid("请先清空该车辆类型的月租套餐价格");
        }
        if (jdbc.sql("SELECT id FROM park_month_card WHERE tenant_id=? AND vehicle_type_id=? AND deleted=0 LIMIT 1 FOR UPDATE")
                .params(tenant,id).query(Long.class).optional().isPresent()) {
            throw CatalogErrors.invalid("月租车辆正在使用此类型，请先调整车辆类型");
        }
        if (jdbc.sql("SELECT id FROM park_vehicle WHERE tenant_id=? AND vehicle_type_id=? LIMIT 1 FOR UPDATE")
                .params(tenant, id).query(Long.class).optional().isPresent()) {
            throw CatalogErrors.invalid("车辆正在使用此类型，请先调整关联车辆");
        }
    }

    @Transactional
    public void delete(long id) {
        long tenant = access.current().tenantId();
        lockCategory(tenant, id);
        checkUnused(tenant, id);
        jdbc.sql("DELETE FROM park_vehicle_type_fee WHERE tenant_id=? AND vehicle_type_id=?").params(tenant,id).update();
        jdbc.sql("UPDATE park_vehicle_type SET deleted=1 WHERE tenant_id=? AND id=?").params(tenant, id).update();
    }
}
