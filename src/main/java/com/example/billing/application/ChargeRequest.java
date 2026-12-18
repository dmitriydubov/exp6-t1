package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Payment;

/**
 * Charge of a payment; {@code paymentId} is the merchant reference and the idempotency key of every attempt.
 */
public record ChargeRequest(String paymentId, String invoiceId, Money amount) {

    public static ChargeRequest of(Payment payment) {
        return new ChargeRequest(payment.id(), payment.invoiceId(), payment.amount());
    }
}
