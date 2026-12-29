package cn.iocoder.yudao.module.parking.catalog.service;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ProjectSettingsService {
    private final ProjectAccess access;
    private final CatalogService catalog;
    private final JdbcClient db;

    public record Settings(int releaseDays,
                           String province,
                           boolean cancelAllowed,
                           int moneyDigits,
                           int otherSeconds,
                           int sameSeconds,
                           boolean recentEnabled,
                           int recentHours,
                           boolean debtNotice,
                           boolean militaryAuto,
                           boolean zeroAuto,
                           boolean temporaryReentry,
                           boolean fullAuto,
                           String overflowMode) {}
    public record Change(@Positive long projectId,@NotBlank String field,@NotBlank @Size(max=18) String value,Boolean collectHere) {
        public Change(long projectId,String field,String value) { this(projectId,field,value,null); }
    }
    public record Lookup(@Positive long projectId,@NotEmpty @Size(max=20) List<@NotBlank @Size(max=24) String> plates) {}
    public record Debt(String plateNo,long dueCents) {}

    public static Settings read(JdbcClient db,long tenant,long project) {
        return db.sql("""
                SELECT release_days,province,cancel_allowed,money_digits,other_seconds,same_seconds,
                       recent_enabled,recent_hours,debt_notice,military_auto,zero_auto,temporary_reentry,full_auto,overflow_mode FROM park_project
                WHERE tenant_id=? AND id=? AND deleted=0
                """).params(tenant,project).query(Settings.class).optional().orElseThrow(CatalogErrors::notFound);
    }

    public Settings get(long project) {
        var scope=access.current();
        catalog.scopedProject(project,scope);
        return read(db,scope.tenantId(),project);
    }

    public record InnerRule(long id,String name) {}
    public record InnerSettings(Long ruleId,boolean collectHere,List<InnerRule> rules) {}

    public InnerSettings inner(long project) {
        var scope=access.current();
        catalog.scopedProject(project,scope);
        long tenant=scope.tenantId();
        var rules=availableRules(tenant,project);
        return db.sql("SELECT inner_rule_id,inner_collect_here FROM park_project WHERE tenant_id=? AND id=? AND deleted=0")
                .params(tenant,project).query((rs,n)->new InnerSettings(rs.getObject(1,Long.class),rs.getBoolean(2),rules)).single();
    }

    private List<InnerRule> availableRules(long tenant,long project) {
        return db.sql("""
                SELECT r.id,r.name FROM park_fee_rule r WHERE r.tenant_id=? AND r.project_id=? AND r.enabled=1
                AND EXISTS (SELECT 1 FROM park_fee_rule_version v WHERE v.tenant_id=r.tenant_id
                    AND v.project_id=r.project_id AND v.rule_id=r.id AND v.effective_at<=?)
                ORDER BY r.name,r.id
                """).params(tenant,project,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)).query(InnerRule.class).list();
    }

    @Transactional
    public void save(Change change) {
        var scope=access.current();
        catalog.scopedProject(change.projectId(),scope);
        String field=change.field(), value=change.value();
        if ("innerRuleId".equals(field)) {
            if (!value.matches("0|[1-9][0-9]{0,17}")) throw CatalogErrors.invalid("请选择内场计费规则");
            long rule=Long.parseLong(value);
            if (rule!=0 && change.collectHere()==null) throw CatalogErrors.invalid("请选择内场费用收取位置");
            if (rule!=0 && availableRules(scope.tenantId(),change.projectId()).stream().noneMatch(r->r.id()==rule))
                throw CatalogErrors.invalid("请选择本车场已生效的计费规则");
            db.sql("UPDATE park_project SET inner_rule_id=NULLIF(?,0),inner_collect_here=? WHERE tenant_id=? AND id=? AND deleted=0")
                    .params(rule,rule!=0 && Boolean.TRUE.equals(change.collectHere()),scope.tenantId(),change.projectId()).update();
            return;
        }
        String column=switch(field) {
            case "releaseDays" -> "release_days";
            case "province" -> "province";
            case "cancelAllowed" -> "cancel_allowed";
            case "moneyDigits" -> "money_digits";
            case "otherSeconds" -> "other_seconds";
            case "sameSeconds" -> "same_seconds";
            case "recentEnabled" -> "recent_enabled";
            case "recentHours" -> "recent_hours";
            case "militaryAuto" -> "military_auto";
            case "zeroAuto" -> "zero_auto";
            case "temporaryReentry" -> "temporary_reentry";
            case "overflowMode" -> "overflow_mode";
            case "fullAuto" -> "full_auto";
            case "debtNotice" -> "debt_notice";
            default -> throw CatalogErrors.invalid("未知车场设置");
        };
        Object checked=switch(field) {
            case "overflowMode" -> {
                if (!List.of("DENY","TEMP","SMART").contains(value)) throw CatalogErrors.invalid("无效的多车共用车位方案");
                yield value;
            }
            case "province" -> {
                if (!value.matches("[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼港澳台]"))
                    throw CatalogErrors.invalid("请选择有效省份简称");
                yield value;
            }
            case "cancelAllowed","recentEnabled","debtNotice","militaryAuto","zeroAuto","temporaryReentry","fullAuto" -> {
                if (!value.matches("true|false")) throw CatalogErrors.invalid("开关值无效");
                yield Boolean.valueOf(value);
            }
            default -> {
                int max=switch(field) {
                    case "moneyDigits" -> 2;
                    case "releaseDays" -> 3650;
                    case "recentHours" -> 87600;
                    default -> 3600;
                };
                int min=field.equals("recentHours") ? 1 : 0;
                if (!value.matches("[0-9]{1,5}") || Integer.parseInt(value)<min || Integer.parseInt(value)>max)
                    throw CatalogErrors.invalid("请输入 "+min+" 至 "+max+" 的整数");
                yield Integer.valueOf(value);
            }
        };
        db.sql("UPDATE park_project SET "+column+"=? WHERE tenant_id=? AND id=? AND deleted=0")
                .params(checked,scope.tenantId(),change.projectId()).update();
    }

    public List<Debt> debts(Lookup query) {
        if (!get(query.projectId()).debtNotice()) return List.of();
        return db.sql("""
                SELECT plate_no,SUM(due_cents) AS due_cents FROM park_order
                WHERE tenant_id=:tenant AND project_id=:project AND status='UNPAID' AND due_cents>0
                  AND plate_no IN (:plates) GROUP BY plate_no
                """).param("tenant",access.current().tenantId()).param("project",query.projectId())
                .param("plates",query.plates()).query(Debt.class).list();
    }
}
