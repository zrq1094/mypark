package cn.iocoder.yudao.module.parking.session.service;

import cn.iocoder.yudao.module.parking.billing.BillingEngine;
import cn.iocoder.yudao.module.parking.billing.FeeRule;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

final class InnerBilling {
    private InnerBilling() {}

    static Stay open(List<Stay> stays) {
        return stays.isEmpty() || stays.getLast().exitAt()!=null ? null : stays.getLast();
    }

    static boolean outerGrace(List<Stay> stays, Order order) {
        return stays.isEmpty() || (order.calculatedAt()!=null && open(stays)==null
                && order.calculatedAt().isAfter(stays.getLast().exitAt()));
    }

    record Balance(long originalCents,long discountCents,long dueCents) {}

    static Balance balance(long original,Order order) {
        long discount=order==null?0:Math.min(original,order.discountCents());
        return new Balance(original,discount,Math.max(0,original-discount-(order==null?0:order.paidCents())));
    }

    static Balance outer(BillingEngine engine, ParkingLedger ledger, Visit visit, FeeRule rule,
                         Instant from,Instant until,Order order,List<Stay> stays) {
        var pauses=new ArrayList<BillingEngine.Pause>();
        long total=0;
        for (Stay stay:stays) {
            if (stay.exitAt()==null) throw CatalogErrors.invalid("车辆尚未离开内场");
            if (stay.ruleVersionId()==null) continue;
            var start=stay.entryAt().toInstant(ZoneOffset.UTC);
            var end=stay.exitAt().toInstant(ZoneOffset.UTC);
            pauses.add(new BillingEngine.Pause(start,end));
            if (stay.collectHere()) {
                total=Math.addExact(total,stay.settledCents());
            } else if (start.isBefore(until) && end.isAfter(from)) {
                var inner=ledger.rule(visit.tenantId(),visit.projectId(),stay.ruleVersionId())
                        .orElseThrow(()->CatalogErrors.invalid("内场收费规则版本不存在"));
                total=Math.addExact(total,engine.quote(inner,start.isBefore(from)?from:start,
                        end.isAfter(until)?until:end,0,0,false).originalCents());
            }
        }
        return balance(Math.addExact(total,engine.quote(rule,from,until,0,0,false,pauses).originalCents()),order);
    }
}
