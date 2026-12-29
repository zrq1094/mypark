package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.ZipInputStream;

final class MonthlyWorkbook {
    static final int LIMIT = 500;
    static final List<String> HEAD = List.of("车牌号","车辆类型","车位数","开始时间","结束时间","车位号","车位名称",
            "车主姓名","手机号码","车主住址","应付金额（元）","支付金额（元）","备注","收费套餐");
    private static final int[] WIDTH = {34,22,12,25,25,18,22,16,20,36,20,20,36,18};

    static CellStyle header(Sheet sheet, boolean export) {
        return header(sheet,export,HEAD,WIDTH);
    }

    static CellStyle header(Sheet sheet, boolean export, List<String> labels, int[] widths) {
        var book = sheet.getWorkbook();
        var font = book.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        var header = book.createCellStyle();
        header.setFont(font);
        header.setFillForegroundColor(IndexedColors.DARK_TEAL.getIndex());
        header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        var text = book.createCellStyle();
        text.setDataFormat(book.createDataFormat().getFormat("@"));
        var first = sheet.createRow(0);
        first.setHeightInPoints(26);
        for (int i=0; i<labels.size(); i++) {
            var cell = first.createCell(i);
            cell.setCellValue(labels.get(i));
            cell.setCellStyle(header);
            sheet.setColumnWidth(i,widths[i]*256);
            sheet.setDefaultColumnStyle(i,text);
        }
        if (export) {
            var state = first.createCell(HEAD.size());
            state.setCellValue("启用");
            state.setCellStyle(header);
            sheet.setColumnWidth(HEAD.size(),12*256);
        }
        sheet.createFreezePane(1,1);
        return header;
    }

    static byte[] template(List<String> names, String zone) {
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("月租车辆");
            var guide = book.createSheet("填写说明");
            var header = header(sheet,false);
            guide.setColumnWidth(0,110*256);
            guide.setColumnWidth(1,36*256);
            String[] notes = {
                "月租车辆导入说明 · 每行一条月租，最多 500 条",
                "只填写第一页，保留表头和列顺序。前四列及收费套餐必填。请粘贴值，不使用公式。",
                "车牌号示例   湘A12345，湘B67890   多车可用逗号、空格或换行分隔，最多 20 个。",
                "车辆类型请从下拉列表选择。车位数填写正整数，超过名额的车辆按临时车计费。",
                "有效期使用停车场时区 " + zone + "，例如 2027-01-01 00:00:00 到 2027-02-01 00:00:00，结束时刻不包含在内。",
                "固定套餐可留空应付金额及结束时间。自定义必须填写结束时间和整笔应付金额。支付金额以元填写，最多两位小数，留空按 0 元处理。",
                "仅新增，不覆盖已有记录。同一车牌的有效期不能重叠。"
            };
            for (int i=0; i<notes.length; i++) guide.createRow(i).createCell(0).setCellValue(notes[i]);
            guide.getRow(0).getCell(0).setCellStyle(header);
            guide.getRow(0).createCell(1).setCellValue("可选车辆类型");
            guide.getRow(0).getCell(1).setCellStyle(header);
            for (int i=0; i<names.size(); i++) {
                Row row = guide.getRow(i+1);
                if (row == null) row = guide.createRow(i+1);
                row.createCell(1).setCellValue(names.get(i));
            }
            var picker = sheet.getDataValidationHelper();
            sheet.addValidationData(picker.createValidation(picker.createExplicitListConstraint(
                    new String[]{"月套餐","季套餐","半年套餐","年套餐","自定义"}),new CellRangeAddressList(1,LIMIT,13,13)));
            if (!names.isEmpty()) {
                var range = book.createName();
                range.setNameName("VehicleTypes");
                range.setRefersToFormula("'填写说明'!$B$2:$B$"+(names.size()+1));
                var helper = sheet.getDataValidationHelper();
                var validation = helper.createValidation(helper.createFormulaListConstraint("VehicleTypes"),
                        new CellRangeAddressList(1,LIMIT,1,1));
                validation.setShowErrorBox(true);
                sheet.addValidationData(validation);
            }
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw CatalogErrors.invalid("无法生成月租模板");
        }
    }

    record Line(int number, List<String> values, String error) {}

    static List<Line> read(MultipartFile file) {
        if (file.isEmpty() || file.getSize()>2*1024*1024) throw CatalogErrors.invalid("请选择不超过 2 MB 的非空 xlsx 文件");
        try {
            // Bound decompressed data before constructing the workbook in memory.
            try (var zip = new ZipInputStream(file.getInputStream())) {
                int entries=0, size=0;
                byte[] buffer = new byte[8192];
                while (zip.getNextEntry()!=null) {
                    if (++entries>256) throw CatalogErrors.invalid("工作簿内容过多，请使用导入模板");
                    int n;
                    while ((n=zip.read(buffer))!=-1) {
                        size+=n;
                        if (size>12*1024*1024) throw CatalogErrors.invalid("工作簿内容过大，请拆分后导入");
                    }
                }
            }
            try (var in = file.getInputStream(); var book = new XSSFWorkbook(in)) {
                var sheet = book.getSheetAt(0);
                if (sheet.getRow(0)==null || !cells(sheet.getRow(0)).equals(HEAD)) {
                    throw CatalogErrors.invalid("首行表头不匹配，请下载最新模板并保留列顺序");
                }
                var lines = new ArrayList<Line>();
                for (Row row : sheet) {
                    if (row.getRowNum()==0) continue;
                    try {
                        var values = cells(row);
                        if (values.stream().allMatch(String::isBlank)) continue;
                        lines.add(new Line(row.getRowNum()+1,values,null));
                    } catch (IllegalArgumentException e) {
                        lines.add(new Line(row.getRowNum()+1,List.of(),e.getMessage()));
                    }
                    if (lines.size()>LIMIT) throw CatalogErrors.invalid("一次最多导入 500 条月租");
                }
                if (lines.isEmpty()) throw CatalogErrors.invalid("首个工作表没有月租数据");
                return lines;
            }
        } catch (ServiceException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw CatalogErrors.invalid("无法读取文件，请使用未加密的 xlsx 模板");
        }
    }

    private static List<String> cells(Row row) {
        var values = new ArrayList<>(Collections.nCopies(HEAD.size(),""));
        for (Cell cell : row) {
            int i = cell.getColumnIndex();
            if (cell.getCellType()==CellType.BLANK) continue;
            if ((i==HEAD.size() || (i==13 && "启用".equals(row.getSheet().getRow(0).getCell(i) == null
                    ? "" : row.getSheet().getRow(0).getCell(i).toString()))) && cell.getCellType()==CellType.STRING) {
                if (row.getRowNum()==0 && "启用".equals(cell.getStringCellValue())) continue;
                var title = row.getSheet().getRow(0).getCell(i);
                if (row.getRowNum()>0 && title!=null && "启用".equals(title.getStringCellValue())) {
                    if ("是".equals(cell.getStringCellValue())) continue;
                    throw new IllegalArgumentException("仅支持导入已启用的月租");
                }
            }
            if (i>=HEAD.size()) throw new IllegalArgumentException("存在模板以外的数据列");
            String value = switch (cell.getCellType()) {
                case STRING -> cell.getStringCellValue().strip();
                case NUMERIC -> (i==3 || i==4) && DateUtil.isCellDateFormatted(cell)
                        ? cell.getLocalDateTimeCellValue().format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss"))
                        : BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
                default -> throw new IllegalArgumentException(HEAD.get(i)+"请填写文本或数值，不支持公式或错误单元格");
            };
            values.set(i,value);
        }
        if (row.getRowNum()==0 && values.get(13).isBlank()) values.set(13,HEAD.get(13));
        return values;
    }

    static void amount(Row row, int index, long cents, CellStyle style) {
        var cell = row.createCell(index);
        cell.setCellValue(BigDecimal.valueOf(cents,2).doubleValue());
        cell.setCellStyle(style);
    }
}
