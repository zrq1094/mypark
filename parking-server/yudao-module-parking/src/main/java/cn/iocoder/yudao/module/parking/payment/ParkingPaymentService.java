package cn.iocoder.yudao.module.parking.payment;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.monitor.realtime.ParkingSignal;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import cn.iocoder.yudao.module.parkingpayment.MockPaymentProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class ParkingPaymentService {
    private final ProjectAccess access;
    private final ParkingLedger ledger;
    private final ParkingSessionService sessions;
    private final ObjectProvider<MockPaymentProvider> mockProvider;
    private final ApplicationEventPublisher events;

    public boolean mockEnabled() {
        return mockProvider.getIfAvailable() != null;
    }

    @Transactional
    public Receipt pay(long projectId, long orderId, long amount, String reference) {
        ProjectAccess.Scope scope = access.current();
        scope.require(projectId);
        MockPaymentProvider provider = mockProvider.getIfAvailable();
        if (provider == null) {
            throw CatalogErrors.invalid("模拟支付未启用");
        }
        var callback = provider.createPayment(orderId, amount, reference);
        if (!provider.verifyCallback(callback)) {
            throw CatalogErrors.invalid("模拟回调校验失败");
        }
        ledger.lockProject(scope.tenantId(), projectId).orElseThrow(CatalogErrors::notFound);
        var order = ledger.orderById(scope.tenantId(), projectId, orderId).orElseThrow(CatalogErrors::notFound);
        var previous = ledger.payment(scope.tenantId(), reference);
        if (previous.isPresent()) {
            var transaction = previous.get();
            if (transaction.projectId() != projectId || transaction.orderId() != orderId || transaction.amountCents() != amount) {
                throw CatalogErrors.invalid("该模拟交易编号已用于其他付款");
            }
            return new Receipt(transaction.id(), true, true, null);
        }
        if (!"UNPAID".equals(order.status()) || amount != order.dueCents()) {
            throw CatalogErrors.invalid("订单状态或付款金额不匹配");
        }
        var visit = ledger.visit(scope.tenantId(), projectId, order.sessionId()).orElseThrow(CatalogErrors::notFound);
        if (!"PENDING_EXIT".equals(visit.status())) {
            throw CatalogErrors.invalid("停车会话未处于待离场状态");
        }
        long paymentId = ledger.pay(order, reference, amount, SecurityFrameworkUtils.getLoginUserId(), Instant.now());
        String command = sessions.afterPayment(visit);
        if (command != null) {
            ledger.setExitCommand(visit, command);
        }
        events.publishEvent(new ParkingSignal("PAYMENT_SUCCESS", scope.tenantId(), projectId, visit.exitLaneId(), false));
        return new Receipt(paymentId, true, false, command);
    }

    public record Receipt(long paymentId, boolean simulated, boolean duplicate, String commandId) {}
}
