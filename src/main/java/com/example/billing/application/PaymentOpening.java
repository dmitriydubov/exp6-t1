package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentTransitions;
import java.time.Clock;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes a {@code PENDING} payment of an invoice before the gateway is called, or finds it by its idempotency key.
 */
public class PaymentOpening {

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final InvoicePaymentGuard guard;
    private final IdGenerator ids;
    private final Clock clock;

    public PaymentOpening(
            InvoiceRepository invoices,
            PaymentRepository payments,
            InvoicePaymentGuard guard,
            IdGenerator ids,
            Clock clock
    ) {
        this.invoices = invoices;
        this.payments = payments;
        this.guard = guard;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    public PaymentResult open(PayInvoiceCommand command) {
        String invoiceId = InputValidator.requireKey(command.invoiceId(), "invoiceId");
        String key = InputValidator.requireKey(command.idempotencyKey(), "idempotencyKey");
        Invoice invoice = invoices.lockById(invoiceId).orElseThrow(() -> BillingException.notFound(invoiceId));
        Optional<Payment> existing = payments.findByIdempotencyKey(invoiceId, key);
        if (existing.isPresent()) {
            return new PaymentResult(existing.get(), true);
        }
        guard.requireChangeable(invoice);
        Payment created = PaymentTransitions.open(ids.nextId(), invoice, key, clock.instant());
        payments.insert(created);
        return new PaymentResult(created, false);
    }
}
