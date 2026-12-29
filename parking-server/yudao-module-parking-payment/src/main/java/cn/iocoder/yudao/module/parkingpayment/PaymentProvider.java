package cn.iocoder.yudao.module.parkingpayment;

public interface PaymentProvider {
    Payment createPayment(long orderId, long amountCents, String transactionNo);
    Payment queryPayment(String transactionNo);
    void closePayment(String transactionNo);
    Payment refund(String transactionNo, String refundNo, long amountCents);
    Payment queryRefund(String refundNo);
    boolean verifyCallback(Payment payment);

    record Payment(long orderId, long amountCents, String transactionNo, String provider,
                   boolean simulated, String status) {}
}
