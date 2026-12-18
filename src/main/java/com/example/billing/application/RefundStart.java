package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;

/**
 * Refund written as {@code PENDING} or found by its idempotency key, with the payment it returns.
 */
public record RefundStart(Refund refund, Payment payment, boolean replayed) {
}
