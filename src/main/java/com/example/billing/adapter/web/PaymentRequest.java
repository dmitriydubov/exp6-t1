package com.example.billing.adapter.web;

/**
 * Body of {@code POST /api/invoices/{invoiceId}/payments}.
 */
public record PaymentRequest(String idempotencyKey) {
}
