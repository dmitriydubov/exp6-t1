package com.example.billing.application;

import com.example.billing.domain.RefundIntent;

public record RefundCommand(String paymentId, String idempotencyKey, String amount) {

    /**
     * Checks {@code paymentId}, {@code idempotencyKey}, then {@code amount}.
     */
    public RefundIntent validate() {
        return new RefundIntent(InputValidator.requireKey(paymentId, "paymentId"),
                InputValidator.requireKey(idempotencyKey, "idempotencyKey"),
                AmountValidator.requirePositiveAmount(amount, "amount"));
    }
}
