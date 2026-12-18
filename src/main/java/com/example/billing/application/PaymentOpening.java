package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentTransitions;
import java.time.Clock;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes a {@code PENDING} payment of an invoice before the gateway is called, or finds it by its idempotency key; the
 * invoice row stays locked until the transaction ends.
 */
public class PaymentOpening {

    private final PaymentRepository payments;
    private final InvoicePaymentGuard guard;
    private final IdGenerator ids;
    private final Clock clock;

    public PaymentOpening(PaymentRepository payments, InvoicePaymentGuard guard, IdGenerator ids, Clock clock) {
        this.payments = payments;
        this.guard = guard;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    public PaymentResult open(PaymentIntent intent) {
        Invoice invoice = guard.lock(intent.invoiceId());
        Optional<Payment> existing = payments.findByIdempotencyKey(invoice.id(), intent.idempotencyKey());
        if (existing.isPresent()) {
            return new PaymentResult(existing.get(), true);
        }
        guard.requireChangeable(invoice);
        Payment created = PaymentTransitions.open(ids.nextId(), invoice, intent.idempotencyKey(), clock.instant());
        payments.insert(created);
        return new PaymentResult(created, false);
    }
}
