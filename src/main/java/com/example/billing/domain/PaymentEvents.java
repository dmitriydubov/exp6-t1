package com.example.billing.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Names and payloads of payment outbox and audit events.
 */
public final class PaymentEvents {

    public static final String AGGREGATE_INVOICE = "INVOICE";
    public static final String AGGREGATE_PAYMENT = "PAYMENT";
    public static final String INVOICE_PAID = "INVOICE_PAID";
    public static final String PAYMENT_FAILED = "PAYMENT_FAILED";
    public static final String PAYMENT_REFUNDED = "PAYMENT_REFUNDED";
    public static final String PAYMENT_SUCCEEDED = "PAYMENT_SUCCEEDED";

    private static final String PAYMENT_ID = "paymentId";
    private static final String INVOICE_ID = "invoiceId";
    private static final String AMOUNT = "amount";

    private PaymentEvents() {
    }

    public static Map<String, String> invoicePaid(Invoice paidInvoice, Payment payment) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put(INVOICE_ID, paidInvoice.id());
        payload.put("accountId", paidInvoice.accountId());
        payload.put("subscriptionId", paidInvoice.subscriptionId());
        payload.put(PAYMENT_ID, payment.id());
        payload.put(AMOUNT, payment.amount().toString());
        payload.put("paidAt", paidInvoice.paidAt().toString());
        return Collections.unmodifiableMap(payload);
    }

    public static Map<String, String> paymentFailed(Payment payment) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put(PAYMENT_ID, payment.id());
        payload.put(INVOICE_ID, payment.invoiceId());
        payload.put("reason", payment.failureReason());
        return Collections.unmodifiableMap(payload);
    }

    public static Map<String, String> paymentRefunded(Payment refundedPayment, Refund refund) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put(PAYMENT_ID, refundedPayment.id());
        payload.put("refundId", refund.id());
        payload.put(AMOUNT, refund.amount().toString());
        payload.put("refundedTotal", refundedPayment.refundedAmount().toString());
        return Collections.unmodifiableMap(payload);
    }

    public static String paymentSucceededAudit(Payment payment) {
        return "invoiceId=" + payment.invoiceId() + ",amount=" + payment.amount() + ",chargeId=" + payment.chargeId();
    }

    public static String paymentRefundedAudit(Payment refundedPayment, Refund refund) {
        return "refundId=" + refund.id() + ",amount=" + refund.amount()
                + ",refundedTotal=" + refundedPayment.refundedAmount();
    }
}
