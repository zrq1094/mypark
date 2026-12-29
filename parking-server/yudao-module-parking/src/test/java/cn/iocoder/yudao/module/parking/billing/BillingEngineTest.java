package cn.iocoder.yudao.module.parking.billing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class BillingEngineTest {
    @org.junit.jupiter.api.Test void dayBoundary() {
        var r = new FeeRule(1, 0, false, 500, 300, 3000, 0, "DAY24", null, "Asia/Shanghai");
        var start = java.time.Instant.EPOCH;
        var engine = new BillingEngine();
        assertEquals(3000, engine.quote(r,start,start.plusSeconds(86400),0,0,false).dueCents());
        assertEquals(3500, engine.quote(r,start,start.plusSeconds(86401),0,0,false).dueCents());
    }

    @org.junit.jupiter.api.Test void nightAndDay() {
        var rates = java.util.List.of(new FeeRule.Rate("08:00",500L,300L,3000L),
                new FeeRule.Rate("20:00",100L,100L,300L));
        var r = new FeeRule(1, 600, true, 0, 0, 0, 0, "PERIODS",
                cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(rates), "Asia/Shanghai");
        var start = java.time.Instant.parse("2026-01-01T11:40:00Z");
        var engine = new BillingEngine();
        assertEquals(500, engine.quote(r,start,start.plusSeconds(1200),0,0,false).dueCents());
        assertEquals(800, engine.quote(r,start,start.plusSeconds(44400),0,0,false).dueCents());
        assertEquals(1100, engine.quote(r,start,start.plusSeconds(44401),100,100,false).dueCents());
        org.junit.jupiter.api.Assertions.assertFalse(FeeRule.validRates(rates.reversed()));
    }

    private static final Instant ENTRY = Instant.parse("2026-12-09T08:00:00Z");
    private final BillingEngine engine = new BillingEngine();

    @ParameterizedTest
    @CsvSource({
            "0,false,0,0",
            "599,false,0,0",
            "600,false,0,0",
            "601,false,500,601",
            "3600,false,500,3600",
            "3601,false,800,3601",
            "3601,true,500,3001",
            "4201,true,800,3601",
            "86400,false,2500,86400"
    })
    void calculatesFreePeriodHoursAndCap(long seconds, boolean deduct, long amount, long billableSeconds) {
        var rule = new FeeRule(1, 600, deduct, 500, 300, 2500, 900);
        var quote = engine.quote(rule, ENTRY, ENTRY.plusSeconds(seconds), 0, 0, false);
        assertEquals(amount, quote.originalCents());
        assertEquals(billableSeconds, quote.billableSeconds());
        assertEquals(seconds, quote.durationSeconds());
    }

    @Test
    void tracksExistingPaymentAndDiscountAndNeverReturnsANegativeAmount() {
        var rule = new FeeRule(2, 600, false, 500, 300, 2500, 900);
        var quote = engine.quote(rule, ENTRY, ENTRY.plusSeconds(3601), 300, 200, false);
        assertEquals(800, quote.originalCents());
        assertEquals(300, quote.dueCents());
        assertEquals(2, quote.ruleVersion());
        assertEquals(0, engine.quote(rule, ENTRY, ENTRY.plusSeconds(601), 1000, 50, false).dueCents());
    }

    @Test
    void usesHalfOpenMembershipPeriodAndWaivesEligibleVehicles() {
        assertTrue(engine.monthlyValid(ENTRY, ENTRY.plusSeconds(600), ENTRY));
        assertFalse(engine.monthlyValid(ENTRY, ENTRY.plusSeconds(600), ENTRY.plusSeconds(600)));
        var rule = new FeeRule(1, 0, false, 500, 300, 2500, 900);
        assertEquals(0, engine.quote(rule, ENTRY, ENTRY.plusSeconds(10000), 0, 0, true).dueCents());
    }

    @Test
    void validatesPaymentGracePeriod() {
        assertTrue(engine.insideGrace(ENTRY, ENTRY.plusSeconds(900), 900));
        assertFalse(engine.insideGrace(ENTRY, ENTRY.plusSeconds(901), 900));
        assertFalse(engine.insideGrace(ENTRY, ENTRY.minusSeconds(1), 900));
    }

    @Test
    void rejectsTimeReversal() {
        var rule = new FeeRule(1, 0, false, 500, 300, 2500, 900);
        assertThrows(IllegalArgumentException.class,
                () -> engine.quote(rule, ENTRY, ENTRY.minusMillis(1), 0, 0, false));
    }
}
