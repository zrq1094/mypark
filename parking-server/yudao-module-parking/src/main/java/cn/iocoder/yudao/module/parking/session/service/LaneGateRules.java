package cn.iocoder.yudao.module.parking.session.service;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogType;
import cn.iocoder.yudao.module.parking.catalog.service.CatalogService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;

@Service
@RequiredArgsConstructor
public class LaneGateRules {
    private final ProjectAccess access;
    private final CatalogService catalog;
    private final JdbcClient jdbc;

    public enum Mode { AUTO, MANUAL, DENY }
    public enum Missing { INHERIT, DENY, AUTO, MINIMUM, RECENT }
    public record Row(long typeId, String name, String category, int typeCode, String mode,
                      String noEntryMode, Integer recentMinutes, Long minimumCents) {}
    public record Policy(Missing noEntryMode, Integer recentMinutes, Long minimumCents) {
        public void validate(boolean exit) {
            if (!exit && noEntryMode != Missing.DENY) throw CatalogErrors.invalid("仅出口车道支持无入场记录设置");
            if (noEntryMode == Missing.RECENT && (recentMinutes == null || recentMinutes < 1 || recentMinutes > 5256000)) {
                throw CatalogErrors.invalid("请输入 1 至 5256000 的整数分钟");
            }
            if (noEntryMode == Missing.MINIMUM && (minimumCents == null || minimumCents < 1 || minimumCents > 100000000L)) {
                throw CatalogErrors.invalid("最低收费应在 0.01 至 1000000 元之间");
            }
        }
    }
    public record Change(@Positive long typeId, @NotNull Mode mode, Missing noEntryMode, Integer recentMinutes, Long minimumCents) {
        public Change(long typeId, Mode mode) { this(typeId, mode, null, null, null); }
    }
    public record Save(@Positive long laneId, @NotEmpty @Size(max=500) List<@NotNull @Valid Change> rules) {}

    public record Target(long id,String name,String code,boolean enabled) {}
    public record Batch(@Positive long laneId, @NotBlank String direction,
                        @NotEmpty List<@NotNull @Positive Long> targets,
                        @Size(max=500) List<@NotNull @Valid Change> rules,
                        boolean copyMode, boolean copyMissing, Integer seconds, Boolean recordEntry) {}

    public List<Target> targets(long id) {
        var source=catalog.get(CatalogType.LANE,id);
        return jdbc.sql("""
                SELECT id,name,code,enabled FROM park_lane
                WHERE tenant_id=? AND project_id=? AND direction=? AND deleted=0 ORDER BY name,id
                """).params(access.current().tenantId(),source.projectId(),source.direction()).query(Target.class).list();
    }

    @Transactional
    public int apply(Batch batch) {
        var source=catalog.get(CatalogType.LANE,batch.laneId());
        long tenant=access.current().tenantId(), project=source.projectId();
        boolean exit="EXIT".equals(source.direction());
        if (!batch.direction().equals(source.direction())) throw CatalogErrors.invalid("车道方向已变化，请重新打开设置");
        var ids=batch.targets().stream().distinct().sorted().toList();
        if (ids.size()!=batch.targets().size()) throw CatalogErrors.invalid("车道不能重复");
        jdbc.sql("SELECT id FROM park_project WHERE tenant_id=? AND id=? AND deleted=0 FOR UPDATE")
                .params(tenant,project).query(Long.class).optional().orElseThrow(CatalogErrors::notFound);
        var check=new java.util.TreeSet<>(ids);
        check.add(batch.laneId());
        var valid=jdbc.sql("""
                SELECT id FROM park_lane WHERE tenant_id=:tenant AND project_id=:project AND direction=:direction
                  AND deleted=0 AND id IN (:ids) ORDER BY id FOR UPDATE
                """).param("tenant",tenant).param("project",project).param("direction",batch.direction())
                .param("ids",List.copyOf(check)).query(Long.class).list();
        if (valid.size()!=check.size()) throw CatalogErrors.invalid("所选车道已变化或不属于同一车场和方向，请刷新");
        if (batch.rules()==null) {
            if (batch.seconds()==null && batch.recordEntry()==null) throw CatalogErrors.invalid("请选择要同步的车道设置");
            if (batch.seconds()!=null && (batch.seconds()<0 || batch.seconds()>(exit?3600:25)))
                throw CatalogErrors.invalid("弹窗时间超出范围");
            if (exit && batch.recordEntry()!=null) throw CatalogErrors.invalid("出口不能设置超时入场");
            jdbc.sql("""
                    UPDATE park_lane SET popup_seconds=COALESCE(:seconds,popup_seconds),
                      record_timeout_entry=COALESCE(:record,record_timeout_entry)
                    WHERE tenant_id=:tenant AND project_id=:project AND id IN (:ids) AND deleted=0
                    """).param("seconds",batch.seconds()).param("record",batch.recordEntry())
                    .param("tenant",tenant).param("project",project).param("ids",ids).update();
        } else {
            if (batch.rules().isEmpty() || (!batch.copyMode() && !batch.copyMissing()) || (!exit && batch.copyMissing()))
                throw CatalogErrors.invalid("请选择适用的开闸设置");
            var changes=batch.rules().stream().map(c -> batch.copyMissing()?c:new Change(c.typeId(),c.mode())).toList();
            for (long id : ids) writeRules(tenant,project,exit,new Save(id,changes),batch.copyMode());
        }
        return ids.size();
    }

    public int popupSeconds(long id) {
        var lane = catalog.get(CatalogType.LANE, id);
        return jdbc.sql("SELECT popup_seconds FROM park_lane WHERE tenant_id=? AND project_id=? AND id=? AND deleted=0")
                .params(access.current().tenantId(), lane.projectId(), id).query(Integer.class).single();
    }

    public record Popup(int seconds, boolean recordEntry) {}

    public Popup popup(long id) {
        var lane = catalog.get(CatalogType.LANE, id);
        return jdbc.sql("SELECT popup_seconds AS seconds,record_timeout_entry AS record_entry FROM park_lane WHERE tenant_id=? AND project_id=? AND id=? AND deleted=0")
                .params(access.current().tenantId(),lane.projectId(),id).query(Popup.class).single();
    }

    public void savePopup(long id, int seconds, Boolean recordEntry) {
        if (seconds < 0 || seconds > 3600) throw CatalogErrors.invalid("弹窗时间应为 0 至 3600 秒");
        var lane = catalog.get(CatalogType.LANE, id);
        boolean entry = "ENTRY".equals(lane.direction());
        if (entry && seconds > 25) throw CatalogErrors.invalid("入口倒计时最长为 25 秒");
        jdbc.sql("UPDATE park_lane SET popup_seconds=?,record_timeout_entry=COALESCE(?,record_timeout_entry) WHERE tenant_id=? AND project_id=? AND id=? AND deleted=0")
                .params(seconds, entry ? recordEntry : Boolean.FALSE, access.current().tenantId(), lane.projectId(), id).update();
    }

    public List<Row> list(long laneId) {
        var lane = catalog.get(CatalogType.LANE, laneId);
        return jdbc.sql("""
                SELECT t.id AS type_id,t.name,t.category,t.type_code,COALESCE(r.gate_mode,'AUTO') AS mode,
                       COALESCE(r.no_entry_mode,?) AS no_entry_mode,r.recent_minutes,r.minimum_cents
                FROM park_vehicle_type t LEFT JOIN park_lane_gate_rule r
                  ON r.tenant_id=t.tenant_id AND r.project_id=? AND r.lane_id=? AND r.vehicle_type_id=t.id
                WHERE t.tenant_id=? AND t.deleted=0 ORDER BY t.id
                """).params("EXIT".equals(lane.direction()) ? "INHERIT" : "DENY", lane.projectId(), laneId, access.current().tenantId()).query(Row.class).list();
    }

    @Transactional
    public void save(Save form) {
        long tenant = access.current().tenantId();
        var lane = catalog.get(CatalogType.LANE, form.laneId());
        long project = lane.projectId();
        jdbc.sql("SELECT id FROM park_project WHERE tenant_id=? AND id=? AND deleted=0 FOR UPDATE")
                .params(tenant,project).query(Long.class).optional().orElseThrow(CatalogErrors::notFound);
        jdbc.sql("SELECT id FROM park_lane WHERE tenant_id=? AND project_id=? AND id=? AND deleted=0 FOR UPDATE")
                .params(tenant,project,form.laneId()).query(Long.class).optional().orElseThrow(CatalogErrors::notFound);
        writeRules(tenant,project,"EXIT".equals(lane.direction()),form,true);
    }

    private void writeRules(long tenant,long project,boolean exit,Save form,boolean copyMode) {
        var seen = new HashSet<Long>();
        for (Change change : form.rules().stream().sorted(java.util.Comparator.comparingLong(Change::typeId)).toList()) {
            if (!seen.add(change.typeId())) throw CatalogErrors.invalid("车辆类型重复");
            jdbc.sql("SELECT id FROM park_vehicle_type WHERE tenant_id=? AND id=? AND deleted=0 FOR UPDATE")
                    .params(tenant,change.typeId()).query(Long.class).optional().orElseThrow(CatalogErrors::notFound);
            Policy policy = change.noEntryMode() == null
                    ? jdbc.sql("SELECT no_entry_mode,recent_minutes,minimum_cents FROM park_lane_gate_rule WHERE tenant_id=? AND project_id=? AND lane_id=? AND vehicle_type_id=?")
                        .params(tenant,project,form.laneId(),change.typeId()).query(Policy.class).optional()
                        .orElse(new Policy(exit ? Missing.INHERIT : Missing.DENY,null,null))
                    : new Policy(change.noEntryMode(), change.noEntryMode() == Missing.RECENT ? change.recentMinutes() : null,
                            change.noEntryMode() == Missing.MINIMUM ? change.minimumCents() : null);
            policy.validate(exit);
            Mode mode=copyMode?change.mode():Mode.valueOf(jdbc.sql("""
                    SELECT gate_mode FROM park_lane_gate_rule WHERE tenant_id=? AND project_id=? AND lane_id=? AND vehicle_type_id=?
                    FOR UPDATE
                    """).params(tenant,project,form.laneId(),change.typeId()).query(String.class).optional().orElse("AUTO"));
            if (mode == Mode.AUTO && policy.noEntryMode() == (exit ? Missing.INHERIT : Missing.DENY)) {
                jdbc.sql("DELETE FROM park_lane_gate_rule WHERE tenant_id=? AND project_id=? AND lane_id=? AND vehicle_type_id=?")
                        .params(tenant,project,form.laneId(),change.typeId()).update();
            } else {
                jdbc.sql("""
                        INSERT INTO park_lane_gate_rule(tenant_id,project_id,lane_id,vehicle_type_id,gate_mode,operator_id,
                            no_entry_mode,recent_minutes,minimum_cents)
                        VALUES(:tenant,:project,:lane,:type,:mode,:operator,:missing,:minutes,:cents)
                        ON DUPLICATE KEY UPDATE gate_mode=:mode,operator_id=:operator,no_entry_mode=:missing,
                            recent_minutes=:minutes,minimum_cents=:cents
                        """).param("tenant",tenant).param("project",project).param("lane",form.laneId())
                        .param("type",change.typeId()).param("mode",mode.name())
                        .param("operator",SecurityFrameworkUtils.getLoginUserId()).param("missing",policy.noEntryMode().name())
                        .param("minutes",policy.recentMinutes()).param("cents",policy.minimumCents()).update();
            }
        }
    }

    public boolean restricted(long tenant, long project, long lane) {
        return !jdbc.sql("SELECT lane_id FROM park_lane_gate_rule WHERE tenant_id=? AND project_id=? AND lane_id=? LIMIT 1")
                .params(tenant,project,lane).query(Long.class).list().isEmpty();
    }

    public Mode resolve(long tenant, long project, long lane, String plate, String category) {
        if ("BLACKLIST".equals(category)) return Mode.DENY;
        // A registered subtype wins. Otherwise use the first type of the effective billing category.
        return Mode.valueOf(matched(tenant, project, lane, plate, category, "gate_mode").query(String.class).optional().orElse("AUTO"));
    }

    public boolean deniesMissing(long tenant,long project,long lane,String plate,String category) {
        return matched(tenant,project,lane,plate,category,"no_entry_mode").query(String.class)
                .optional().filter("DENY"::equals).isPresent();
    }

    public Policy missing(long tenant, long project, long lane, String plate, String category) {
        return matched(tenant, project, lane, plate, category, "no_entry_mode,recent_minutes,minimum_cents")
                .query(Policy.class).optional().filter(policy -> policy.noEntryMode()!=Missing.INHERIT)
                .orElseGet(() -> jdbc.sql("""
                        SELECT recent_hours FROM park_project WHERE tenant_id=? AND id=? AND recent_enabled=TRUE
                        """).params(tenant,project).query(Integer.class).optional()
                        .map(hours -> new Policy(Missing.RECENT,hours*60,null))
                        .orElse(new Policy(Missing.DENY,null,null)));
    }

    private JdbcClient.StatementSpec matched(long tenant, long project, long lane, String plate, String category, String fields) {
        var now = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        return jdbc.sql("""
                SELECT %s FROM park_lane_gate_rule
                 WHERE tenant_id=? AND project_id=? AND lane_id=? AND vehicle_type_id=COALESCE(
                   (SELECT m.vehicle_type_id FROM park_month_access m
                     WHERE m.tenant_id=? AND m.project_id=? AND m.plate_no=? AND m.enabled=1 AND ?='MONTHLY'
                       AND m.starts_at<=? AND m.ends_at>? ORDER BY m.ends_at DESC,m.id DESC LIMIT 1),
                   (SELECT v.vehicle_type_id FROM park_vehicle v
                     WHERE v.tenant_id=? AND v.project_id=? AND v.plate_no=? AND v.enabled=1 LIMIT 1),
                   (SELECT t.id FROM park_vehicle_type t
                     WHERE t.tenant_id=? AND t.category=? AND t.deleted=0 ORDER BY t.id LIMIT 1))
                """.formatted(fields)).params(tenant,project,lane,tenant,project,plate,category,now,now,
                        tenant,project,plate,tenant,category);
    }

    public record Pending(long deviceId, long laneId, String plateNo) {}

    public Pending pending(long tenant, long project, long id) {
        return jdbc.sql("""
                SELECT p.device_id,p.lane_id,p.plate_no FROM park_pass_record p
                WHERE p.tenant_id=? AND p.project_id=? AND p.id=? AND p.decision='MANUAL_REQUIRED'
                  AND (p.entry_deadline IS NULL OR p.entry_deadline>UTC_TIMESTAMP(3))
                  AND p.historical=0 AND p.popup_timeout_at IS NULL AND p.event_type='PLATE_RECOGNITION'
                  AND p.occurred_at BETWEEN DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 25 SECOND) AND UTC_TIMESTAMP(3)
                  AND NOT EXISTS(SELECT 1 FROM park_pass_record n WHERE n.tenant_id=p.tenant_id
                      AND n.project_id=p.project_id AND n.lane_id=p.lane_id AND n.historical=0 AND n.id>p.id)
                FOR UPDATE
                """).params(tenant,project,id).query(Pending.class).optional()
                .orElseThrow(() -> CatalogErrors.invalid("该车辆已处理或识别已过期，请重新识别"));
    }

    public void finish(long tenant, long project, long id, String eventId) {
        String decision = jdbc.sql("SELECT decision FROM park_pass_record WHERE tenant_id=? AND project_id=? AND event_id=?")
                .params(tenant,project,eventId).query(String.class).single();
        if (!"PENDING_ENTRY".equals(decision) && !"PENDING_EXIT".equals(decision)) {
            throw CatalogErrors.invalid("当前车辆不满足放行条件，请重新识别并核对费用和车位");
        }
        jdbc.sql("UPDATE park_pass_record SET decision='MANUAL_APPROVED' WHERE tenant_id=? AND project_id=? AND id=?")
                .params(tenant,project,id).update();
    }

    public void paymentDecision(long tenant, long project, long device, String eventId, Mode mode) {
        jdbc.sql("""
                UPDATE park_pass_record SET decision=? WHERE tenant_id=? AND project_id=? AND device_id=?
                AND event_id=? AND decision='PAYMENT_REQUIRED' AND historical=0
                """).params(mode == Mode.DENY ? "LANE_DENIED" : "MANUAL_REQUIRED",tenant,project,device,eventId).update();
    }
}
