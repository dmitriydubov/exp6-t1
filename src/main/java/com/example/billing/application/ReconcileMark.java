package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;

/**
 * What one reconciliation run did with one stuck payment or refund.
 */
public enum ReconcileMark {
    SUCCEEDED,
    FAILED,
    STILL_PENDING,
    CLOSED_ELSEWHERE;

    public static ReconcileMark of(Payment settled) {
        return settled.status() == PaymentStatus.SUCCEEDED ? SUCCEEDED : FAILED;
    }

    public static ReconcileMark of(Refund settled) {
        return settled.status() == RefundStatus.SUCCEEDED ? SUCCEEDED : FAILED;
    }
}
