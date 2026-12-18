package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.PaymentTransitions;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundIntent;
import com.example.billing.domain.RefundTransitions;
import java.time.Clock;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes a {@code PENDING} refund under the lock of its payment row, or finds it by its idempotency key; successful and
 * pending refunds together never exceed the payment amount.
 */
public class RefundOpening {

    private static final Set<PaymentStatus> REFUNDABLE =
            EnumSet.of(PaymentStatus.SUCCEEDED, PaymentStatus.PARTIALLY_REFUNDED);

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final IdGenerator ids;
    private final Clock clock;

    public RefundOpening(PaymentRepository payments, RefundRepository refunds, IdGenerator ids, Clock clock) {
        this.payments = payments;
        this.refunds = refunds;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    public RefundStart open(RefundCommand command) {
        String paymentId = InputValidator.requireKey(command.paymentId(), "paymentId");
        String key = InputValidator.requireKey(command.idempotencyKey(), "idempotencyKey");
        Money amount = AmountValidator.requirePositiveAmount(command.amount(), "amount");
        Payment payment = payments.lockById(paymentId).orElseThrow(() -> BillingException.notFound(paymentId));
        Optional<Refund> existing = refunds.findByIdempotencyKey(paymentId, key);
        if (existing.isPresent()) {
            return replay(existing.get(), payment, amount);
        }
        requireRefundable(payment, amount);
        Refund created = RefundTransitions.open(ids.nextId(), new RefundIntent(paymentId, key, amount), clock.instant());
        refunds.insert(created);
        return new RefundStart(created, payment, false);
    }

    private static RefundStart replay(Refund existing, Payment payment, Money amount) {
        if (existing.amount().compareTo(amount) != 0) {
            throw BillingException.conflict("IDEMPOTENCY_CONFLICT", existing.idempotencyKey());
        }
        return new RefundStart(existing, payment, true);
    }

    private void requireRefundable(Payment payment, Money amount) {
        if (!REFUNDABLE.contains(payment.status())) {
            throw BillingException.unprocessable("PAYMENT_NOT_REFUNDABLE", payment.status().name());
        }
        Money remaining = PaymentTransitions.refundable(payment, refunds.sumPending(payment.id()));
        if (amount.compareTo(remaining) > 0) {
            throw BillingException.unprocessable("REFUND_EXCEEDS_PAYMENT", remaining.toString());
        }
    }
}
