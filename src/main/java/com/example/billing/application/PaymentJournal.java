package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceCalculator;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentEvents;
import com.example.billing.domain.PaymentStatus;
import java.time.Instant;

/**
 * Writes the consequences of a closed payment in the caller's transaction: the paid invoice, outbox and audit events.
 */
public class PaymentJournal {

    private final InvoiceRepository invoices;
    private final OutboxWriter outbox;
    private final AuditService audit;

    public PaymentJournal(InvoiceRepository invoices, OutboxWriter outbox, AuditService audit) {
        this.invoices = invoices;
        this.outbox = outbox;
        this.audit = audit;
    }

    public void record(Invoice invoice, Payment payment, Instant paidAt) {
        if (payment.status() == PaymentStatus.SUCCEEDED) {
            recordPaid(invoice, payment, paidAt);
        }
        if (payment.status() == PaymentStatus.FAILED) {
            outbox.append(PaymentEvents.AGGREGATE_PAYMENT, payment.id(), PaymentEvents.PAYMENT_FAILED,
                    PaymentEvents.paymentFailed(payment));
        }
    }

    private void recordPaid(Invoice invoice, Payment payment, Instant paidAt) {
        audit.append(PaymentEvents.AGGREGATE_PAYMENT, payment.id(), PaymentEvents.PAYMENT_SUCCEEDED,
                PaymentEvents.paymentSucceededAudit(payment));
        if (invoices.markPaidIfOpen(invoice.id(), paidAt)) {
            Invoice paid = InvoiceCalculator.markPaid(invoice, paidAt);
            outbox.append(PaymentEvents.AGGREGATE_INVOICE, paid.id(), PaymentEvents.INVOICE_PAID,
                    PaymentEvents.invoicePaid(paid, payment));
            audit.append(PaymentEvents.AGGREGATE_INVOICE, paid.id(), PaymentEvents.INVOICE_PAID, "total=" + paid.total());
        }
    }
}
