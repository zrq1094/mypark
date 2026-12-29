package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;

@Service
@RequiredArgsConstructor
public class MonthlyRenewalHistory {
    private final ProjectAccess access;
    private final JdbcClient jdbc;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final String SELECT = """
            SELECT id,plate_no,created_at,package_months,space_count,unit_cents,due_cents,paid_cents,
                   previous_start,previous_end,starts_at,ends_at,operator_id
            """;
    private static final String ORDER = " ORDER BY created_at DESC,id DESC";
    public record Filter(@Positive long projectId, @Size(max=24) String plate, String from, String to) {}
    public record Entry(long id,String plateNo,String createdAt,String packageName,int spaceCount,Long unitCents,
                        long dueCents,long paidCents,String previousStart,String previousEnd,String startsAt,String endsAt,long operatorId) {}

    private record Query(String where, Map<String,Object> params, DateTimeFormatter time) {
        String date(ResultSet rs, String field) throws SQLException {
            return time.format(rs.getObject(field,LocalDateTime.class).toInstant(ZoneOffset.UTC));
        }

        Entry read(ResultSet rs) throws SQLException {
            String term = switch (rs.getInt("package_months")) {
                case MonthlyRateService.CUSTOM -> "自定义";
                case 1 -> "月套餐";
                case 3 -> "季套餐";
                case 6 -> "半年套餐";
                case 12 -> "年套餐";
                default -> rs.getInt("package_months")+"个月";
            };
            return new Entry(rs.getLong("id"),rs.getString("plate_no"),date(rs,"created_at"),term,
                    rs.getInt("space_count"),rs.getObject("unit_cents",Long.class),rs.getLong("due_cents"),rs.getLong("paid_cents"),
                    date(rs,"previous_start"),date(rs,"previous_end"),date(rs,"starts_at"),date(rs,"ends_at"),rs.getLong("operator_id"));
        }
    }

    private Query query(Filter filter) {
        var scope = access.current();
        scope.require(filter.projectId());
        var zone = ZoneId.of(jdbc.sql("SELECT timezone FROM park_project WHERE tenant_id=? AND id=? AND deleted=0")
                .params(scope.tenantId(),filter.projectId()).query(String.class).optional().orElseThrow(CatalogErrors::notFound));
        String where = " FROM park_month_renewal WHERE tenant_id=:tenant AND project_id=:project";
        Map<String,Object> params = new HashMap<>();
        params.put("tenant",scope.tenantId());
        params.put("project",filter.projectId());
        if (filter.plate()!=null && !filter.plate().isBlank()) {
            where += " AND LOCATE(:plate,plate_no)>0";
            params.put("plate",filter.plate().strip().toUpperCase(Locale.ROOT));
        }
        try {
            if (filter.from()!=null) {
                where += " AND created_at>=:start";
                params.put("start",utc(filter.from(),zone));
            }
            if (filter.to()!=null) {
                // Include every millisecond in the selected final second.
                var end = utc(filter.to(),zone);
                if (params.containsKey("start") && end.isBefore((LocalDateTime)params.get("start")))
                    throw CatalogErrors.invalid("续费结束时间不能早于开始时间");
                where += " AND created_at<:end";
                params.put("end",end.plusSeconds(1));
            }
        } catch (DateTimeException e) {
            throw CatalogErrors.invalid("续费时间格式应为 yyyy-MM-dd HH:mm:ss");
        }
        return new Query(where,params,TIME.withZone(zone));
    }

    private static LocalDateTime utc(String value, ZoneId zone) {
        return LocalDateTime.parse(value,TIME).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    public PageResult<Entry> page(Filter filter, PageParam page) {
        var q = query(filter);
        var count = jdbc.sql("SELECT COUNT(*)"+q.where()).params(q.params()).query(Long.class).single();
        var rows = jdbc.sql(SELECT+q.where()+ORDER+" LIMIT :size OFFSET :offset").params(q.params())
                .param("size",page.getPageSize()).param("offset",(page.getPageNo()-1L)*page.getPageSize())
                .query((rs,i)->q.read(rs)).list();
        return new PageResult<>(rows,count);
    }

    public byte[] export(Filter filter) {
        var q = query(filter);
        try (var book = new SXSSFWorkbook(100); var out = new ByteArrayOutputStream()) {
            book.setCompressTempFiles(true);
            var sheet = book.createSheet("月租车续费记录");
            var labels = List.of("车牌号","续费时间","收费套餐","车位数","套餐单价（元）","应付金额（元）","支付金额（元）",
                    "原开始时间","原到期时间","续费起算时间","续费后到期时间","操作员编号");
            MonthlyWorkbook.header(sheet,false,labels,new int[]{32,24,15,12,19,19,19,24,24,24,24,16});
            var money = book.createCellStyle();
            money.setDataFormat(book.createDataFormat().getFormat("#,##0.00"));
            var plates = book.createCellStyle();
            plates.setWrapText(true);
            int count = jdbc.sql(SELECT+q.where()+ORDER).params(q.params()).query(rs -> {
                int index = 0;
                while (rs.next()) {
                    var item = q.read(rs);
                    var row = sheet.createRow(++index);
                    var cell = row.createCell(0);
                    cell.setCellValue(item.plateNo().replace(",", "\n"));
                    cell.setCellStyle(plates);
                    row.setHeightInPoints(item.plateNo().split(",").length*19f);
                    row.createCell(1).setCellValue(item.createdAt());
                    row.createCell(2).setCellValue(item.packageName());
                    row.createCell(3).setCellValue(item.spaceCount());
                    if (item.unitCents()!=null) MonthlyWorkbook.amount(row,4,item.unitCents(),money);
                    MonthlyWorkbook.amount(row,5,item.dueCents(),money);
                    MonthlyWorkbook.amount(row,6,item.paidCents(),money);
                    row.createCell(7).setCellValue(item.previousStart());
                    row.createCell(8).setCellValue(item.previousEnd());
                    row.createCell(9).setCellValue(item.startsAt());
                    row.createCell(10).setCellValue(item.endsAt());
                    row.createCell(11).setCellValue(String.valueOf(item.operatorId()));
                }
                return index;
            });
            if (count==0) throw CatalogErrors.invalid("没有符合条件的续费记录");
            sheet.setAutoFilter(new CellRangeAddress(0,count,0,labels.size()-1));
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw CatalogErrors.invalid("生成续费记录文件失败，请重试");
        }
    }
}
