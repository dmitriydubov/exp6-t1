package com.example.billing.domain;

import java.time.Instant;
import java.util.Optional;

/**
 * Pure functions that open, settle and refund payments, returning new records.
 */
public final class PaymentTransitions {

    private PaymentTransitions() {
    }

    public static Payment open(String id, Invoice invoice, String idempotencyKey, Instant now) {
        return new Payment(id, invoice.id(), invoice.accountId(), idempotencyKey, invoice.total(), Money.ZERO,
                PaymentStatus.PENDING, null, null, 0, now, now);
    }

    public static Payment settle(Payment current, ChargeVerdict verdict, int attempts, Instant now) {
        String chargeId = Optional.ofNullable(verdict.chargeId()).orElse(current.chargeId());
        return new Payment(current.id(), current.invoiceId(), current.accountId(), current.idempotencyKey(),
                current.amount(), current.refundedAmount(), verdict.status(), chargeId, verdict.failureReason(),
                attempts, current.createdAt(), now);
    }

    public static Payment refund(Payment current, Money amount, Instant now) {
        Money refunded = current.refundedAmount().add(amount);
        PaymentStatus status = refunded.compareTo(current.amount()) == 0
                ? PaymentStatus.REFUNDED
                : PaymentStatus.PARTIALLY_REFUNDED;
        return new Payment(current.id(), current.invoiceId(), current.accountId(), current.idempotencyKey(),
                current.amount(), refunded, status, current.chargeId(), current.failureReason(),
                current.attempts(), current.createdAt(), now);
    }

    public static Money refundable(Payment payment, Money pendingRefunds) {
        return payment.amount().subtract(payment.refundedAmount()).subtract(pendingRefunds);
    }
}
