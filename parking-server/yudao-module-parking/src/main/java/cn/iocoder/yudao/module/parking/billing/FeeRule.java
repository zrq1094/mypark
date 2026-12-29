package cn.iocoder.yudao.module.parking.billing;

import java.util.List;
import jakarta.validation.constraints.*;

public record FeeRule(long version, long freeSeconds, boolean deductFree, long firstHourCents,
                      long laterHourCents, long maxCents, long graceSeconds, String billingMode,
                      String rateJson, String billingZone) {
    public FeeRule(long version, long freeSeconds, boolean deductFree, long firstHourCents,
                   long laterHourCents, long maxCents, long graceSeconds) {
        this(version, freeSeconds, deductFree, firstHourCents, laterHourCents, maxCents, graceSeconds,
                "LEGACY", null, "Asia/Shanghai");
    }

    public record Rate(@NotNull String start,
                       @NotNull @Min(0) @Max(100000000) Long firstHourCents,
                       @NotNull @Min(0) @Max(100000000) Long laterHourCents,
                       @NotNull @Min(0) @Max(100000000) Long maxCents) {}

    public static boolean validRates(List<Rate> rates) {
        if (rates == null || rates.size() < 2 || rates.size() > 24) return false;
        String previous = "";
        for (Rate rate : rates) {
            if (rate == null || rate.start() == null || !rate.start().matches("([01][0-9]|2[0-3]):[0-5][0-9]")
                    || previous.compareTo(rate.start()) >= 0) return false;
            previous = rate.start();
        }
        return true;
    }

    public FeeRule {
        if (version <= 0 || freeSeconds < 0 || firstHourCents < 0 || laterHourCents < 0 || maxCents < 0 || graceSeconds < 0) {
            throw new IllegalArgumentException("无效的收费规则");
        }
    }
}
