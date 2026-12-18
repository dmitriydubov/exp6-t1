package com.example.billing.adapter.web;

/**
 * Body of {@code POST /api/payments/{paymentId}/refunds}; the amount is a decimal string with at most two decimals.
 */
public record RefundRequest(String idempotencyKey, String amount) {
}
