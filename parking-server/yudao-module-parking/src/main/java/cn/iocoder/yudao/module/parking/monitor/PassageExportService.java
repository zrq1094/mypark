package cn.iocoder.yudao.module.parking.monitor;

import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class PassageExportService {
    private final ParkingReadService reads;
    private final JdbcClient jdbc;

    private static final int BATCH = 500;
    private static final Map<String,String> LABELS = Map.ofEntries(
            Map.entry("IN_PARK","已入场"), Map.entry("EXITED","已出场"), Map.entry("ENTRY","入口"), Map.entry("EXIT","出口"),
            Map.entry("FREE","免费车"), Map.entry("MONTHLY","月租车"), Map.entry("TEMPORARY","临时车"),
            Map.entry("VIP","贵宾车"), Map.entry("BLACKLIST","黑名单"), Map.entry("PAID","已付款"), Map.entry("UNPAID","待付款"),
            Map.entry("BLUE","蓝牌车"), Map.entry("GREEN","绿牌车"), Map.entry("YELLOW","黄牌车"), Map.entry("WHITE","白牌车"),
            Map.entry("BLACK","黑牌车"));

    @Transactional(readOnly = true)
    public byte[] export(long project, PassageFilter filter, boolean realtimeOnly, boolean showOrders) {
        return workbook(reads.passageQuery(project,filter,realtimeOnly,true),false,showOrders,false);
    }

    @Transactional(readOnly = true)
    public byte[] exportInPark(long project, InParkFilter filter, boolean showImages) {
        return workbook(reads.passageQuery(project,filter.visits(),false,true),true,false,showImages);
    }

    private byte[] workbook(ParkingReadService.PassageQuery query, boolean inPark, boolean showOrders, boolean showImages) {
        String title = inPark ? "在场车辆" : "进出记录";
        var zone = ZoneId.of(jdbc.sql("SELECT timezone FROM park_project WHERE tenant_id=:tenant AND id=:project AND deleted=0")
                .params(query.params()).query(String.class).optional().orElseThrow(CatalogErrors::notFound));
        var headers = new ArrayList<>(List.of("车牌号","车牌类型","车辆类型"));
        if (!inPark) headers.add("订单状态");
        headers.addAll(List.of("车场名称","停车区域","入场时间"));
        if (inPark) {
            if (showImages) headers.add("入场图片");
        } else {
            headers.addAll(List.of("入口车道","出场时间","出口车道","停车时长（分钟）"));
            if (showOrders) headers.addAll(List.of("应收金额（元）","实收金额（元）","付款状态"));
            headers.addAll(List.of("免费原因","记录时间","方向","通道","相机","补传"));
        }
        var now = Instant.now();
        try (var book = new SXSSFWorkbook(100); var out = new ByteArrayOutputStream()) {
            book.setCompressTempFiles(true);
            var money = book.createCellStyle();
            money.setDataFormat(book.createDataFormat().getFormat("#,##0.00"));
            var time = book.createCellStyle();
            time.setDataFormat(book.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            var heading = book.createCellStyle();
            var font = book.createFont();
            font.setBold(true);
            heading.setFont(font);
            heading.setFillForegroundColor(IndexedColors.PALE_BLUE.getIndex());
            heading.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            Long before = null;
            int index = 0;
            Sheet sheet = sheet(book,headers,heading,title);
            while (true) {
                var rows = reads.passageRows(query,showOrders,BATCH,0,before);
                for (var data : rows) {
                    if (index == 1_000_000) {
                        sheet.setAutoFilter(new CellRangeAddress(0,index,0,headers.size()-1));
                        sheet = sheet(book,headers,heading,title);
                        index = 0;
                    }
                    var row = sheet.createRow(++index);
                    var entry = instant(data.get("entryAt"));
                    before = ((Number)data.get("id")).longValue();
                    text(row,data.get("plateNo"));
                    text(row,label(data.get("plateColor")));
                    text(row,data.get("promotedAt")!=null ? "月租车（已补位）" : yes(data.get("monthlyOverflow")) ? "临时车（月租超额）" : label(data.get("vehicleType")));
                    if (!inPark) text(row,label(data.get("status")));
                    text(row,data.get("projectName"));
                    text(row,data.get("areaName"));
                    date(row,entry,zone,time);
                    if (inPark) {
                        if (showImages) {
                            boolean full = data.get("imageId") != null;
                            boolean plate = data.get("plateImageId") != null;
                            text(row,full ? (plate ? "全景、车牌特写" : "全景") : (plate ? "车牌特写" : "无"));
                        }
                        continue;
                    }
                    var exit = instant(data.get("exitAt"));
                    var duration = entry == null ? null : Duration.between(entry,exit == null ? now : exit);
                    text(row,data.get("entryLaneName"));
                    date(row,exit,zone,time);
                    text(row,data.get("exitLaneName"));
                    var minutes = row.createCell(row.getPhysicalNumberOfCells());
                    if (duration != null && !duration.isNegative()) {
                        minutes.setCellValue(Math.round(duration.toMillis() / 600.0) / 100.0);
                    }
                    if (showOrders) {
                        amount(row,data.get("payableCents"),money);
                        amount(row,data.get("paidCents"),money);
                        text(row,label(data.get("paymentStatus")));
                    }
                    boolean free = "EXITED".equals(data.get("status")) &&
                            !(data.get("payableCents") instanceof Number cents && cents.longValue()>0);
                    String type = Objects.toString(data.get("sessionType"),"");
                    text(row,free && ("FREE".equals(type) || "MONTHLY".equals(type)) ? label(type) : "");
                    date(row,instant(data.get("occurredAt")),zone,time);
                    text(row,label(data.get("direction")));
                    text(row,data.get("laneName"));
                    text(row,data.get("deviceName"));
                    text(row,yes(data.get("historical")) ? "是" : "否");
                }
                if (rows.size()<BATCH) break;
            }
            sheet.setAutoFilter(new CellRangeAddress(0,index,0,headers.size()-1));
            book.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw CatalogErrors.invalid(title+"导出失败");
        }
    }

    private static Sheet sheet(Workbook book, List<String> headers, CellStyle heading, String title) {
        Sheet sheet = book.createSheet(title+(book.getNumberOfSheets()+1));
        sheet.createFreezePane(1,1);
        var row = sheet.createRow(0);
        for (int i=0;i<headers.size();i++) {
            var cell = row.createCell(i);
            cell.setCellValue(headers.get(i));
            cell.setCellStyle(heading);
            sheet.setColumnWidth(i,headers.get(i).endsWith("时间") ? 23*256 : 18*256);
        }
        return sheet;
    }

    private static Instant instant(Object value) {
        // DATETIME values are UTC wall times, even on hosts running in the project time zone.
        if (value instanceof java.sql.Timestamp time) return time.toLocalDateTime().toInstant(ZoneOffset.UTC);
        if (value instanceof LocalDateTime time) return time.toInstant(ZoneOffset.UTC);
        return value instanceof java.util.Date date ? date.toInstant() : null;
    }

    private static boolean yes(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number number && number.intValue()!=0;
    }

    private static String label(Object value) {
        String code = Objects.toString(value,"");
        return LABELS.getOrDefault(code.toUpperCase(Locale.ROOT),code);
    }

    private static void text(Row row,Object value) {
        row.createCell(row.getPhysicalNumberOfCells()).setCellValue(Objects.toString(value,""));
    }

    private static void date(Row row,Instant value,ZoneId zone,CellStyle style) {
        var cell = row.createCell(row.getPhysicalNumberOfCells());
        if (value != null) {
            cell.setCellValue(LocalDateTime.ofInstant(value,zone));
            cell.setCellStyle(style);
        }
    }

    private static void amount(Row row,Object value,CellStyle style) {
        var cell = row.createCell(row.getPhysicalNumberOfCells());
        if (value instanceof Number cents) {
            cell.setCellValue(cents.longValue()/100.0);
            cell.setCellStyle(style);
        }
    }
}
