package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Selects payments and refunds that stay {@code PENDING} longer than {@code stuckAfter}, up to 100 of each in write
 * order, payments first, and resolves them one by one.
 */
public class ReconciliationService {

    private static final int BATCH_SIZE = 100;

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final StuckOperationResolver resolver;
    private final Duration stuckAfter;
    private final Clock clock;

    public ReconciliationService(
            PaymentRepository payments,
            RefundRepository refunds,
            StuckOperationResolver resolver,
            Duration stuckAfter,
            Clock clock
    ) {
        this.payments = payments;
        this.refunds = refunds;
        this.resolver = resolver;
        this.stuckAfter = stuckAfter;
        this.clock = clock;
    }

    public ReconcileReport reconcile() {
        Instant cutoff = clock.instant().minus(stuckAfter);
        List<ReconcileMark> marks = new ArrayList<>();
        for (Payment payment : payments.findStuckPending(cutoff, BATCH_SIZE)) {
            marks.add(resolver.resolve(payment));
        }
        for (Refund refund : refunds.findStuckPending(cutoff, BATCH_SIZE)) {
            marks.add(resolver.resolve(refund));
        }
        return ReconcileReport.of(marks);
    }
}
