package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.RefundVerdict;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Closes payments and refunds that stay {@code PENDING} longer than {@code stuckAfter} by asking the gateway for their
 * status: one call per record and run, outside any transaction, then a settlement step per record.
 */
public class ReconciliationService {

    private static final int BATCH_SIZE = 100;

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final PaymentGateway gateway;
    private final PaymentSettlement paymentSettlement;
    private final RefundSettlement refundSettlement;
    private final Duration stuckAfter;
    private final Clock clock;

    public ReconciliationService(
            PaymentRepository payments,
            RefundRepository refunds,
            PaymentGateway gateway,
            PaymentSettlement paymentSettlement,
            RefundSettlement refundSettlement,
            Duration stuckAfter,
            Clock clock
    ) {
        this.payments = payments;
        this.refunds = refunds;
        this.gateway = gateway;
        this.paymentSettlement = paymentSettlement;
        this.refundSettlement = refundSettlement;
        this.stuckAfter = stuckAfter;
        this.clock = clock;
    }

    public ReconcileReport reconcile() {
        Instant cutoff = clock.instant().minus(stuckAfter);
        List<ReconcileMark> marks = new ArrayList<>();
        for (Payment payment : payments.findStuckPending(cutoff, BATCH_SIZE)) {
            marks.add(reconcilePayment(payment));
        }
        for (Refund refund : refunds.findStuckPending(cutoff, BATCH_SIZE)) {
            marks.add(reconcileRefund(refund));
        }
        return ReconcileReport.of(marks);
    }

    private ReconcileMark reconcilePayment(Payment payment) {
        ChargeVerdict verdict = GatewayVerdicts.charge(gateway.findCharge(payment.id()));
        if (verdict.status() == PaymentStatus.PENDING) {
            return ReconcileMark.STILL_PENDING;
        }
        return paymentSettlement.settle(payment, verdict, clock.instant())
                .map(ReconcileMark::of)
                .orElse(ReconcileMark.CLOSED_ELSEWHERE);
    }

    private ReconcileMark reconcileRefund(Refund refund) {
        RefundVerdict verdict = GatewayVerdicts.refund(gateway.findRefund(refund.id()));
        if (verdict.status() == RefundStatus.PENDING) {
            return ReconcileMark.STILL_PENDING;
        }
        return refundSettlement.settle(refund, verdict)
                .map(ReconcileMark::of)
                .orElse(ReconcileMark.CLOSED_ELSEWHERE);
    }
}
