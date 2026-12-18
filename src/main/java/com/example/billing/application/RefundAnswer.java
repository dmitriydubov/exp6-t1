package com.example.billing.application;

/**
 * Refund state returned by the gateway.
 */
public record RefundAnswer(String refundId, GatewayRefundStatus status) {
}
