package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;

/**
 * Refund of a charge; {@code refundId} is the merchant reference and the idempotency key of every attempt.
 */
public record GatewayRefundRequest(String refundId, String chargeId, Money amount) {

    public static GatewayRefundRequest of(Refund refund, Payment payment) {
        return new GatewayRefundRequest(refund.id(), payment.chargeId(), refund.amount());
    }
}
