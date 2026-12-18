package com.example.billing.application;

public record RefundCommand(String paymentId, String idempotencyKey, String amount) {
}
