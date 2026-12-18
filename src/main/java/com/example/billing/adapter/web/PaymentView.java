package com.example.billing.adapter.web;

/**
 * Payment representation; money is a string with two decimals, moments are ISO-8601 UTC, absent values are null.
 */
public record PaymentView(
        String id,
        String invoiceId,
        String accountId,
        String amount,
        String refundedAmount,
        String status,
        String chargeId,
        String failureReason,
        int attempts,
        String createdAt,
        String updatedAt,
        boolean replayed
) {
}
