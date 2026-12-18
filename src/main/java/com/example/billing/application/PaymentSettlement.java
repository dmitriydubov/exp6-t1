package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.PaymentTransitions;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closes a {@code PENDING} payment in one transaction that starts by locking its invoice; a payment another path has
 * already closed stays as it is.
 */
public class PaymentSettlement {

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final PaymentJournal journal;
    private final Clock clock;

    public PaymentSettlement(
            InvoiceRepository invoices,
            PaymentRepository payments,
            PaymentJournal journal,
            Clock clock
    ) {
        this.invoices = invoices;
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
     * Applies a verdict of a webhook event or a status lookup; empty when the payment is no longer pending.
     */
    @Transactional
    public Optional<Payment> settle(Payment known, ChargeVerdict verdict, Instant paidAt) {
        Instant now = clock.instant();
        return transition(known, current -> PaymentTransitions.settle(current, verdict, current.attempts(), now), paidAt);
    }

    private Optional<Payment> transition(Payment known, UnaryOperator<Payment> change, Instant paidAt) {
        Invoice invoice = invoices.lockById(known.invoiceId())
                .orElseThrow(() -> BillingException.notFound(known.invoiceId()));
        Optional<Payment> current = payments.findById(known.id()).filter(p -> p.status() == PaymentStatus.PENDING);
        if (current.isEmpty()) {
            return Optional.empty();
        }
        Payment next = change.apply(current.get());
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
