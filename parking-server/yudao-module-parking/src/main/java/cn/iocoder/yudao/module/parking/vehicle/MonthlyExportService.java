package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

@Service
@RequiredArgsConstructor
public class MonthlyExportService {
    private final ProjectAccess access;
    private final JdbcClient jdbc;

    public byte[] export(long project, String plate) {
        return export(project,plate,MonthlyFilter.EMPTY);
    }

    public byte[] export(long project, String plate, MonthlyFilter filter) {
        var scope = access.current();
        scope.require(project);
        var zone = jdbc.sql("SELECT timezone FROM park_project WHERE tenant_id=? AND id=? AND deleted=0")
                .params(scope.tenantId(),project).query(String.class).optional().orElseThrow(CatalogErrors::notFound);
        var time = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withZone(ZoneId.of(zone));
        String sql = """
                SELECT plate_no, (SELECT t.name FROM park_vehicle_type t WHERE t.tenant_id=c.tenant_id
                    AND t.id=c.vehicle_type_id AND t.deleted=0) AS type_name,space_count,starts_at,ends_at,space_no,space_name,
                    owner_name,mobile,address,due_cents,paid_cents,remark,enabled,package_months
                FROM park_month_card c WHERE tenant_id=:tenant AND project_id=:project
                """;
        var params = new java.util.HashMap<String,Object>();
        params.put("tenant",scope.tenantId());
        params.put("project",project);
        sql += filter.conditions(plate,ZoneId.of(zone),java.time.Instant.now(),params);
        var query = jdbc.sql(sql+" ORDER BY c.id DESC").params(params);
        try (var book = new SXSSFWorkbook(100); var out = new ByteArrayOutputStream()) {
            // Keep exports readable by the importer's streaming ZIP size check.
            book.setZip64Mode(org.apache.commons.compress.archivers.zip.Zip64Mode.AsNeeded);
            book.setCompressTempFiles(true);
            var sheet = book.createSheet("月租车辆");
            MonthlyWorkbook.header(sheet,true);
            var money = book.createCellStyle();
            money.setDataFormat(book.createDataFormat().getFormat("#,##0.00"));
            var plates = book.createCellStyle();
            plates.setWrapText(true);
            var count = query.query(rs -> {
                int index=0;
                while (rs.next()) {
                    Row row = sheet.createRow(++index);
                    String numbers = rs.getString("plate_no");
                    var cell = row.createCell(0);
                    cell.setCellValue(numbers.replace(",", "\n"));
                    cell.setCellStyle(plates);
                    row.setHeightInPoints(numbers.split(",").length * 19f);
                    row.createCell(1).setCellValue(rs.getString("type_name"));
                    row.createCell(2).setCellValue(rs.getInt("space_count"));
                    row.createCell(3).setCellValue(time.format(rs.getObject("starts_at",LocalDateTime.class).toInstant(ZoneOffset.UTC)));
                    row.createCell(4).setCellValue(time.format(rs.getObject("ends_at",LocalDateTime.class).toInstant(ZoneOffset.UTC)));
                    row.createCell(5).setCellValue(rs.getString("space_no"));
                    row.createCell(6).setCellValue(rs.getString("space_name"));
                    row.createCell(7).setCellValue(rs.getString("owner_name"));
                    row.createCell(8).setCellValue(rs.getString("mobile"));
                    row.createCell(9).setCellValue(rs.getString("address"));
                    MonthlyWorkbook.amount(row,10,rs.getLong("due_cents"),money);
                    MonthlyWorkbook.amount(row,11,rs.getLong("paid_cents"),money);
                    row.createCell(12).setCellValue(rs.getString("remark"));
                    row.createCell(13).setCellValue(switch (rs.getInt("package_months")) {
                        case 0 -> rs.wasNull() ? "" : "自定义";
                        case 1 -> "月套餐";
                        case 3 -> "季套餐";
                        case 6 -> "半年套餐";
                        case 12 -> "年套餐";
                        default -> "";
                    });
                    row.createCell(14).setCellValue(rs.getBoolean("enabled") ? "是" : "否");
                }
                return index;
            });
            if (count==0) {
                sheet.flushRows();
                throw CatalogErrors.invalid("没有符合条件的月租车辆");
            }
            sheet.setAutoFilter(new CellRangeAddress(0,count,0,MonthlyWorkbook.HEAD.size()));
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw CatalogErrors.invalid("生成月租车辆文件失败，请重试");
        }
    }
}
