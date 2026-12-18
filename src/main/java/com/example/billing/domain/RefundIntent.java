package com.example.billing.domain;

/**
 * Validated request to return {@code amount} of a payment under an idempotency key.
 */
public record RefundIntent(String paymentId, String idempotencyKey, Money amount) {
}
