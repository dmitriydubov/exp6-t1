package com.example.billing.adapter.web;

/**
 * Refund representation; money is a string with two decimals, moments are ISO-8601 UTC, absent values are null.
 */
public record RefundView(
        String id,
        String paymentId,
        String amount,
        String status,
        String gatewayRefundId,
        String failureReason,
        String createdAt,
        String updatedAt,
        boolean replayed
) {
}
