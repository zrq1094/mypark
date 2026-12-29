package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import jakarta.validation.constraints.Size;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Map;

public record MonthlyFilter(@Size(max=64) String ownerName, @Size(max=24) String mobile,
                            String expiresFrom, String expiresTo, String expiryStatus) {
    public static final MonthlyFilter EMPTY = new MonthlyFilter(null,null,null,null,null);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
            .withResolverStyle(ResolverStyle.STRICT);
    public static final String STATUS = """
            CASE WHEN ends_at<=:asOf THEN 'EXPIRED'
                 WHEN ends_at<=:threshold THEN 'EXPIRING' ELSE 'NORMAL' END AS expiryStatus
            """;

    public boolean hasRange() {
        return expiresFrom!=null || expiresTo!=null;
    }

    public String conditions(String plate, ZoneId zone, Instant now, Map<String,Object> params) {
        String where = " AND deleted=0";
        if (plate!=null && !plate.isBlank()) {
            where += " AND LOCATE(:plate,plate_no)>0";
            params.put("plate",plate.strip().toUpperCase(java.util.Locale.ROOT));
        }
        if (ownerName!=null && !ownerName.isBlank()) {
            where += " AND (LOCATE(:ownerName,owner_name)>0 OR owner_no=:ownerName)";
            params.put("ownerName",ownerName.strip());
        }
        if (mobile!=null && !mobile.isBlank()) {
            where += " AND LOCATE(:mobile,mobile)>0";
            params.put("mobile",mobile.strip());
        }
        try {
            LocalDateTime from = null;
            if (expiresFrom!=null) {
                from = utc(expiresFrom,zone);
                where += " AND ends_at>=:expiresFrom";
                params.put("expiresFrom",from);
            }
            if (expiresTo!=null) {
                var to = utc(expiresTo,zone);
                if (from!=null && to.isBefore(from)) throw CatalogErrors.invalid("到期时间范围不正确");
                where += " AND ends_at<:expiresUntil";
                params.put("expiresUntil",to.plusSeconds(1));
            }
        } catch (DateTimeException e) {
            throw CatalogErrors.invalid("到期时间格式应为 yyyy-MM-dd HH:mm:ss");
        }
        var asOf = LocalDateTime.ofInstant(Instant.ofEpochMilli(now.toEpochMilli()),ZoneOffset.UTC);
        params.put("asOf",asOf);
        params.put("threshold",asOf.plusDays(30));
        return where + switch (expiryStatus==null ? "" : expiryStatus) {
            case "" -> "";
            case "NORMAL" -> " AND ends_at>:threshold";
            case "EXPIRING" -> " AND ends_at>:asOf AND ends_at<=:threshold";
            case "EXPIRED" -> " AND ends_at<=:asOf";
            default -> throw CatalogErrors.invalid("到期状态无效");
        };
    }

    private static LocalDateTime utc(String text, ZoneId zone) {
        return LocalDateTime.parse(text,TIME).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
