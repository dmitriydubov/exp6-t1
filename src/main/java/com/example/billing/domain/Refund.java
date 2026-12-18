package com.example.billing.domain;

import java.time.Instant;

/**
 * Partial or full return of a payment through the payment gateway; {@code gatewayRefundId} and {@code failureReason}
 * may be absent.
 */
public record Refund(
        String id,
        String paymentId,
        String idempotencyKey,
        Money amount,
        RefundStatus status,
        String gatewayRefundId,
        String failureReason,
        Instant createdAt,
        Instant updatedAt
) {
}
