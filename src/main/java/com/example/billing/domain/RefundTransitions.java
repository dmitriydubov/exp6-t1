package com.example.billing.domain;

import java.time.Instant;

/**
 * Pure functions that open and settle refunds, returning new records.
 */
public final class RefundTransitions {

    private RefundTransitions() {
    }

    public static Refund open(String id, RefundIntent intent, Instant now) {
        return new Refund(id, intent.paymentId(), intent.idempotencyKey(), intent.amount(), RefundStatus.PENDING,
                null, null, now, now);
    }

    public static Refund settle(Refund current, RefundVerdict verdict, Instant now) {
        return new Refund(current.id(), current.paymentId(), current.idempotencyKey(), current.amount(),
                verdict.status(), verdict.gatewayRefundId(), verdict.failureReason(), current.createdAt(), now);
    }
}
