package com.example.billing.application;

/**
 * Validated request to pay an invoice under an idempotency key.
 */
public record PaymentIntent(String invoiceId, String idempotencyKey) {
}
