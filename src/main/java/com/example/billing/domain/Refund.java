package com.example.billing.domain;

import java.time.Instant;

/**
 * Partial or full return of a payment through the payment gateway: the validated intent and the state the gateway gave
 * it; {@code gatewayRefundId} and {@code failureReason} may be absent.
 */
public record Refund(
        String id,
        RefundIntent intent,
        RefundStatus status,
        String gatewayRefundId,
        String failureReason,
        Instant createdAt,
        Instant updatedAt
) {

    public String paymentId() {
        return intent.paymentId();
    }

    public String idempotencyKey() {
        return intent.idempotencyKey();
    }

    public Money amount() {
        return intent.amount();
    }
}
