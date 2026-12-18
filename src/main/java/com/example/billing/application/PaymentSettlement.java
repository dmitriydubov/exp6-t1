package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.GatewayEvent;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentTransitions;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closes a {@code PENDING} payment in one transaction that starts by locking its invoice and rereading the payment; the
 * conditional update leaves a payment another path has already closed as it is.
 */
public class PaymentSettlement {

    private final InvoicePaymentGuard guard;
    private final PaymentRepository payments;
    private final PaymentJournal journal;
    private final Clock clock;

    public PaymentSettlement(InvoicePaymentGuard guard, PaymentRepository payments, PaymentJournal journal, Clock clock) {
        this.guard = guard;
        this.payments = payments;
        this.journal = journal;
        this.clock = clock;
    }

    /**
     * Records the answer of the charge calls with their number; returns the current state of the payment.
     */
    @Transactional
    public Payment recordCharge(Payment pending, GatewayCallResult<ChargeAnswer> call) {
        ChargeVerdict verdict = GatewayVerdicts.charge(call.response());
        Instant now = clock.instant();
        return transition(pending, current -> PaymentTransitions.settle(current, verdict, call.attempts(), now), now)
                .orElseGet(() -> reread(pending.id()));
    }

    /**
     * Applies the verdict of a status lookup; the invoice is paid at the moment of the step. Empty when the payment is
     * no longer pending.
     */
    @Transactional
    public Optional<Payment> settle(Payment known, ChargeVerdict verdict) {
        return keepingAttempts(known, verdict, clock.instant());
    }

    /**
     * Applies a webhook event; the invoice is paid at {@code occurredAt}. Empty when the payment is no longer pending.
     */
    @Transactional
    public Optional<Payment> settle(Payment known, GatewayEvent event) {
        return keepingAttempts(known, event.verdict(), event.occurredAt());
    }

    private Optional<Payment> keepingAttempts(Payment known, ChargeVerdict verdict, Instant paidAt) {
        Instant now = clock.instant();
        return transition(known, current -> PaymentTransitions.settle(current, verdict, current.attempts(), now), paidAt);
    }

    private Optional<Payment> transition(Payment known, UnaryOperator<Payment> change, Instant paidAt) {
        Invoice invoice = guard.lock(known.invoiceId());
        Payment next = change.apply(reread(known.id()));
        if (!payments.updateFromPending(next)) {
            return Optional.empty();
        }
        journal.record(invoice, next, paidAt);
        return Optional.of(next);
    }

    private Payment reread(String paymentId) {
        return payments.findById(paymentId).orElseThrow(() -> BillingException.notFound(paymentId));
    }
}
