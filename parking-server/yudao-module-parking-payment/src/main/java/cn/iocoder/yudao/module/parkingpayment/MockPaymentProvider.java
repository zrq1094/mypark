package cn.iocoder.yudao.module.parkingpayment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "mr.payment", name = "mock-enabled", havingValue = "true")
public class MockPaymentProvider implements PaymentProvider {
    public MockPaymentProvider(@Value("${mr.environment:prod}") String environment) {
        if (!("dev".equals(environment) || "test".equals(environment))) {
            throw new IllegalStateException("Mock payment can only run in dev or test.");
        }
    }

    @Override
    public Payment createPayment(long orderId, long amountCents, String transactionNo) {
        if (orderId <= 0 || amountCents <= 0 || !validReference(transactionNo)) {
            throw new IllegalArgumentException("无效的模拟付款参数");
        }
        return new Payment(orderId, amountCents, transactionNo, "MOCK", true, "SUCCESS");
    }

    @Override
    public Payment queryPayment(String transactionNo) {
        throw new UnsupportedOperationException("Query the local payment ledger.");
    }

    @Override
    public void closePayment(String transactionNo) {
        throw new UnsupportedOperationException("Mock payments are captured atomically.");
    }

    @Override
    public Payment refund(String transactionNo, String refundNo, long amountCents) {
        throw new UnsupportedOperationException("Mock refunds are not implemented.");
    }

    @Override
    public Payment queryRefund(String refundNo) {
        throw new UnsupportedOperationException("Mock refunds are not implemented.");
    }

    @Override
    public boolean verifyCallback(Payment payment) {
        return payment.orderId() > 0 && payment.amountCents() > 0 && validReference(payment.transactionNo())
                && payment.simulated() && "MOCK".equals(payment.provider()) && "SUCCESS".equals(payment.status());
    }

    private boolean validReference(String reference) {
        return reference != null && reference.matches("[A-Za-z0-9_-]{8,80}");
    }
}
