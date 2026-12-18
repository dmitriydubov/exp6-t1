package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.RefundVerdict;

/**
 * Resolves one stuck payment or refund: asks the gateway for its status once, outside any transaction, and settles it
 * when the gateway knows the outcome.
 */
public class StuckOperationResolver {

    private final GatewayCalls gateway;
    private final PaymentSettlement payments;
    private final RefundSettlement refunds;

    public StuckOperationResolver(GatewayCalls gateway, PaymentSettlement payments, RefundSettlement refunds) {
        this.gateway = gateway;
        this.payments = payments;
        this.refunds = refunds;
    }

    public ReconcileMark resolve(Payment payment) {
        ChargeVerdict verdict = gateway.chargeStatus(payment);
        if (verdict.status() == PaymentStatus.PENDING) {
            return ReconcileMark.STILL_PENDING;
        }
        return payments.settle(payment, verdict).map(ReconcileMark::of).orElse(ReconcileMark.CLOSED_ELSEWHERE);
    }

    public ReconcileMark resolve(Refund refund) {
        RefundVerdict verdict = gateway.refundStatus(refund);
        if (verdict.status() == RefundStatus.PENDING) {
            return ReconcileMark.STILL_PENDING;
        }
        return refunds.settle(refund, verdict).map(ReconcileMark::of).orElse(ReconcileMark.CLOSED_ELSEWHERE);
    }
}
