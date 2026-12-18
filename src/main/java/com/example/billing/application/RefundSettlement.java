package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentEvents;
import com.example.billing.domain.PaymentTransitions;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.RefundTransitions;
import com.example.billing.domain.RefundVerdict;
import java.time.Clock;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closes a {@code PENDING} refund in one transaction that starts by locking its payment; a successful refund raises the
 * refunded amount of the payment and writes outbox and audit events.
 */
public class RefundSettlement {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final OutboxWriter outbox;
    private final AuditService audit;
    private final Clock clock;

    public RefundSettlement(
            PaymentRepository payments,
            RefundRepository refunds,
            OutboxWriter outbox,
            AuditService audit,
            Clock clock
    ) {
        this.payments = payments;
        this.refunds = refunds;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Applies the verdict; empty when the refund is no longer pending.
     */
    @Transactional
    public Optional<Refund> settle(Refund known, RefundVerdict verdict) {
        Payment payment = payments.lockById(known.paymentId())
                .orElseThrow(() -> BillingException.notFound(known.paymentId()));
        Refund next = RefundTransitions.settle(known, verdict, clock.instant());
        if (!refunds.updateFromPending(next)) {
            return Optional.empty();
        }
        if (next.status() == RefundStatus.SUCCEEDED) {
            recordRefunded(payment, next);
        }
        return Optional.of(next);
    }

    private void recordRefunded(Payment payment, Refund refund) {
        Payment refunded = PaymentTransitions.refund(payment, refund.amount(), refund.updatedAt());
        payments.updateRefunded(refunded);
        outbox.append(PaymentEvents.AGGREGATE_PAYMENT, payment.id(), PaymentEvents.PAYMENT_REFUNDED,
                PaymentEvents.paymentRefunded(refunded, refund));
        audit.append(PaymentEvents.AGGREGATE_PAYMENT, payment.id(), PaymentEvents.PAYMENT_REFUNDED,
                PaymentEvents.paymentRefundedAudit(refunded, refund));
    }
}
