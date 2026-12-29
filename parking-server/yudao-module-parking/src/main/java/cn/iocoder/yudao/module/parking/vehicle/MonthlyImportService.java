package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.vehicle.ParkingConfigurationService.MonthlyForm;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.*;
import java.time.format.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class MonthlyImportService {
    private final ProjectAccess access;
    private final JdbcClient jdbc;
    private final ParkingConfigurationService config;
    private final Validator validator;
    private final MonthlyRateService rates;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-M-d[ H:mm[:ss]]")
            .withResolverStyle(ResolverStyle.STRICT);

    public record Issue(int row, String message) {}
    public record Result(int total, int plateCount, int imported, List<Issue> errors) {}
    private record Parsed(int row, MonthlyForm form) {}
    private record Context(long tenant, ZoneId zone, Map<String,Long> types) {}

    private Context context(long project) {
        var scope = access.current();
        scope.require(project);
        String zone = jdbc.sql("SELECT timezone FROM park_project WHERE tenant_id=? AND id=? AND enabled=1 AND deleted=0")
                .params(scope.tenantId(),project).query(String.class).optional().orElseThrow(CatalogErrors::notFound);
        Map<String,Long> types = new LinkedHashMap<>();
        jdbc.sql("SELECT name,id FROM park_vehicle_type WHERE tenant_id=? AND deleted=0 AND category='MONTHLY' ORDER BY id")
                .param(scope.tenantId()).query(rs -> {
                    while (rs.next()) types.put(rs.getString(1),rs.getLong(2));
                    return types.size();
                });
        return new Context(scope.tenantId(),ZoneId.of(zone),types);
    }

    public byte[] template(long project) {
        var ctx = context(project);
        return MonthlyWorkbook.template(List.copyOf(ctx.types.keySet()),ctx.zone.getId());
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result process(long project, MultipartFile file, boolean preview) {
        var ctx = context(project);
        var lines = MonthlyWorkbook.read(file);
        var parsed = new ArrayList<Parsed>();
        var errors = new ArrayList<Issue>();
        Map<String,List<Parsed>> byPlate = new HashMap<>();
        int plateCount = 0;
        for (var line : lines) {
            try {
                if (line.error()!=null) throw new IllegalArgumentException(line.error());
                var form = parse(project,ctx,line.values());
                var current = new Parsed(line.number(),form);
                for (String plate : form.plates()) {
                    var previous = byPlate.computeIfAbsent(plate,k -> new ArrayList<>());
                    for (var other : previous) {
                        if (other.form.startsAt().isBefore(form.endsAt()) && form.startsAt().isBefore(other.form.endsAt())) {
                            throw new IllegalArgumentException(plate+" 与第 "+other.row+" 行的有效期重叠");
                        }
                    }
                }
                for (String plate : form.plates()) byPlate.get(plate).add(current);
                config.conflictingPlate(ctx.tenant,form,form.plates()).ifPresent(plate -> {
                    throw new IllegalArgumentException(plate+" 与已有月租的有效期重叠");
                });
                parsed.add(current);
                plateCount += form.plates().size();
            } catch (IllegalArgumentException e) {
                errors.add(new Issue(line.number(),e.getMessage()));
            }
        }
        if (preview || !errors.isEmpty()) return new Result(lines.size(),plateCount,0,errors);
        // The regular save path checks the project lock, vehicle type and overlaps again.
        // Throwing on a concurrent change rolls back the entire file.
        for (var line : parsed) {
            try {
                config.saveMonthly(line.form,false);
            } catch (ServiceException e) {
                throw CatalogErrors.invalid("第 "+line.row+" 行保存失败，整批未导入。"+e.getMessage());
            }
        }
        return new Result(lines.size(),plateCount,parsed.size(),List.of());
    }

    private MonthlyForm parse(long project, Context ctx, List<String> values) {
        var plates = Arrays.stream(values.get(0).toUpperCase(Locale.ROOT).split("[\\s，,、;；]+"))
                .filter(s -> !s.isBlank()).toList();
        if (new HashSet<>(plates).size()!=plates.size()) throw new IllegalArgumentException("同一行的车牌号重复");
        Long type = ctx.types.get(values.get(1));
        if (type==null) throw new IllegalArgumentException("请填写车辆类型列表中的名称");
        if (!values.get(2).matches("[1-9][0-9]{0,4}")) throw new IllegalArgumentException("车位数须为 1 至 99999 的整数");
        Instant start = date(values.get(3),ctx.zone,"开始时间");
        Integer months = switch (values.get(13)) {
            case "" -> throw new IllegalArgumentException("请选择收费套餐");
            case "自定义" -> MonthlyRateService.CUSTOM;
            case "月套餐" -> 1;
            case "季套餐" -> 3;
            case "半年套餐" -> 6;
            case "年套餐" -> 12;
            default -> throw new IllegalArgumentException("请从下拉列表选择收费套餐");
        };
        long due = cents(values.get(10),"应付金额");
        Instant end;
        if (months==MonthlyRateService.CUSTOM) {
            end = date(values.get(4),ctx.zone,"自定义结束时间");
            if (values.get(10).isBlank()) throw new IllegalArgumentException("自定义须填写整笔应付金额");
        } else try {
            var price = rates.quote(new MonthlyRateService.Selection(project,type,months,Integer.parseInt(values.get(2)),start));
            end = Instant.ofEpochMilli(price.endsAtMillis());
            if (!values.get(4).isBlank() && !end.equals(date(values.get(4),ctx.zone,"结束时间"))) {
                throw new IllegalArgumentException("结束时间与套餐期限不符");
            }
            if (!values.get(10).isBlank() && due!=price.dueCents()) {
                throw new IllegalArgumentException("应付金额与套餐单价乘车位数不符");
            }
            due = price.dueCents();
        } catch (ServiceException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
        if (!end.isAfter(start)) throw new IllegalArgumentException("结束时间应晚于开始时间");
        var form = new MonthlyForm(null,project,plates,start,end,type,values.get(5),values.get(6),Integer.parseInt(values.get(2)),
                values.get(7),values.get(8),values.get(9),due,cents(values.get(11),"支付金额"),values.get(12),months,0,null,null);
        for (var issue : validator.validate(form)) {
            String field = issue.getPropertyPath().iterator().next().getName();
            throw new IllegalArgumentException(switch (field) {
                case "plates" -> "请填写 1 至 20 个车牌，每个车牌含 2 至 24 个字母、汉字、数字或短横线";
                case "mobile" -> "手机号码格式不正确";
                case "ownerName" -> "车主姓名最多 64 个字符";
                case "address" -> "车主住址最多 255 个字符";
                case "spaceNo" -> "车位号最多 64 个字符";
                case "spaceName" -> "车位名称最多 100 个字符";
                case "remark" -> "备注最多 240 个字符";
                default -> "请检查必填字段和数值范围";
            });
        }
        return form;
    }

    private static long cents(String value, String label) {
        if (value.isBlank()) return 0;
        if (!value.matches("[0-9]{1,9}(\\.[0-9]{1,2})?")) throw new IllegalArgumentException(label+"请填写非负金额，最多两位小数");
        return new BigDecimal(value).movePointRight(2).longValueExact();
    }

    private static Instant date(String value, ZoneId zone, String label) {
        try {
            var time = TIME.parseBest(value.replace('/','-').replace('T',' '),LocalDateTime::from,LocalDate::from);
            var date = time instanceof LocalDateTime t ? t : ((LocalDate)time).atStartOfDay();
            if (date.getYear()<1000) throw new DateTimeException("range");
            return date.atZone(zone).toInstant();
        } catch (DateTimeException e) {
            throw new IllegalArgumentException(label+"无效，请使用 yyyy-MM-dd HH:mm:ss 格式");
        }
    }
}
