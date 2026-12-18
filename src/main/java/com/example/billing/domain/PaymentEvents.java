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
        return payload(INVOICE_ID, paidInvoice.id(), "accountId", paidInvoice.accountId(),
                "subscriptionId", paidInvoice.subscriptionId(), PAYMENT_ID, payment.id(),
                AMOUNT, payment.amount().toString(), "paidAt", paidInvoice.paidAt().toString());
    }

    public static Map<String, String> paymentFailed(Payment payment) {
        return payload(PAYMENT_ID, payment.id(), INVOICE_ID, payment.invoiceId(), "reason", payment.failureReason());
    }

    public static Map<String, String> paymentRefunded(Payment refundedPayment, Refund refund) {
        return payload(PAYMENT_ID, refundedPayment.id(), "refundId", refund.id(), AMOUNT, refund.amount().toString(),
                "refundedTotal", refundedPayment.refundedAmount().toString());
    }

    public static String paymentSucceededAudit(Payment payment) {
        return "invoiceId=" + payment.invoiceId() + ",amount=" + payment.amount() + ",chargeId=" + payment.chargeId();
    }

    public static String paymentRefundedAudit(Payment refundedPayment, Refund refund) {
        return "refundId=" + refund.id() + ",amount=" + refund.amount()
                + ",refundedTotal=" + refundedPayment.refundedAmount();
    }

    private static Map<String, String> payload(String... namesAndValues) {
        Map<String, String> payload = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            payload.put(namesAndValues[i], namesAndValues[i + 1]);
        }
        return Collections.unmodifiableMap(payload);
    }
}
