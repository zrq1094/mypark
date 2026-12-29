package cn.iocoder.yudao.module.parking.billing;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;

@Component
public class BillingEngine {
    public Quote quote(FeeRule rule, Instant entry, Instant cutoff, long paidCents, long discountCents, boolean exempt) {
        return quote(rule,entry,cutoff,paidCents,discountCents,exempt,java.util.List.of());
    }

    public record Pause(Instant start, Instant end) {}

    // Pauses are sorted, disjoint confirmed stays. Period pricing keeps actual wall-clock boundaries.
    public Quote quote(FeeRule rule, Instant entry, Instant cutoff, long paidCents, long discountCents,
                       boolean exempt, java.util.List<Pause> pauses) {
        if (cutoff.isBefore(entry) || paidCents < 0 || discountCents < 0) {
            throw new IllegalArgumentException("计费时间或金额不正确");
        }
        Duration elapsed = runningTime(entry,cutoff,pauses);
        if (!pauses.isEmpty() && !"PERIODS".equals(rule.billingMode()))
            return quote(rule,entry,entry.plus(elapsed),paidCents,discountCents,exempt);
        long seconds = elapsed.getSeconds() + (elapsed.getNano() == 0 ? 0 : 1);
        long billable = exempt || seconds <= rule.freeSeconds() ? 0
                : seconds - (rule.deductFree() ? rule.freeSeconds() : 0);
        long hours = 0, first = 0, later = 0, beforeCap = 0, original = 0;
        var rates = "PERIODS".equals(rule.billingMode())
                ? JsonUtils.parseArray(rule.rateJson(), FeeRule.Rate.class) : null;
        if ("PERIODS".equals(rule.billingMode()) && !FeeRule.validRates(rates))
            throw new IllegalArgumentException("时段配置无效");
        Instant cursor = billable==0 ? cutoff : entry.plusSeconds(seconds - billable);
        for (Pause pause : pauses) {
            if (!pause.start().isBefore(cursor)) break;
            if (pause.end().isAfter(entry))
                cursor = cursor.plus(Duration.between(pause.start().isBefore(entry)?entry:pause.start(),pause.end()));
        }
        while (cursor.isBefore(cutoff)) {
            long initial = rule.firstHourCents(), hourly = rule.laterHourCents(), cap = rule.maxCents();
            Instant end = cutoff;
            if (rates != null) {
                var local = cursor.atZone(ZoneId.of(rule.billingZone()));
                int next = 0;
                while (next < rates.size() && !LocalTime.parse(rates.get(next).start()).isAfter(local.toLocalTime())) next++;
                var rate = rates.get(next == 0 ? rates.size() - 1 : next - 1);
                initial = rate.firstHourCents();
                hourly = rate.laterHourCents();
                cap = rate.maxCents();
                var date = local.toLocalDate().plusDays(next == rates.size() ? 1 : 0);
                end = date.atTime(LocalTime.parse(rates.get(next % rates.size()).start())).atZone(local.getZone()).toInstant();
            } else if ("DAY24".equals(rule.billingMode())) {
                end = cursor.plusSeconds(86400);
            } else if (!"LEGACY".equals(rule.billingMode())) {
                throw new IllegalArgumentException("未知计费模式");
            }
            if (end.isAfter(cutoff)) end = cutoff;
            if (!end.isAfter(cursor)) throw new IllegalArgumentException("时段边界无效");
            Duration span = runningTime(cursor,end,pauses);
            if (span.isZero()) {
                cursor=end;
                continue;
            }
            long units = Math.ceilDiv(span.getSeconds() + (span.getNano() == 0 ? 0 : 1), 3600);
            long extra = Math.multiplyExact(units - 1, hourly);
            long gross = Math.addExact(initial, extra);
            hours += units;
            first = Math.addExact(first, initial);
            later = Math.addExact(later, extra);
            beforeCap = Math.addExact(beforeCap, gross);
            original = Math.addExact(original, cap == 0 ? gross : Math.min(cap, gross));
            cursor = end;
        }
        long discount = Math.min(discountCents, original);
        long due = Math.max(0, original - discount - paidCents);
        return new Quote(seconds, billable, original, discount, paidCents, due, rule.version(),
                new Detail(hours, first, later, beforeCap - original));
    }

    private static Duration runningTime(Instant start, Instant end, java.util.List<Pause> pauses) {
        Duration result=Duration.between(start,end);
        for (Pause p : pauses) {
            if (!p.start().isBefore(end)) break;
            if (!p.end().isAfter(start)) continue;
            result=result.minus(Duration.between(p.start().isBefore(start)?start:p.start(),
                    p.end().isAfter(end)?end:p.end()));
        }
        return result;
    }

    public boolean monthlyValid(Instant start, Instant end, Instant at) {
        return !at.isBefore(start) && at.isBefore(end);
    }

    public boolean insideGrace(Instant paidAt, Instant at, long graceSeconds) {
        return paidAt != null && !at.isBefore(paidAt) && !at.isAfter(paidAt.plusSeconds(graceSeconds));
    }

    public record Quote(long durationSeconds, long billableSeconds, long originalCents, long discountCents,
                        long paidCents, long dueCents, long ruleVersion, Detail details) {}

    public record Detail(long roundedHours, long firstHourCents, long laterHoursCents, long capReductionCents) {}
}
