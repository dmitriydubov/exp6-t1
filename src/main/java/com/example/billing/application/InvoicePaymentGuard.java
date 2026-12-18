package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.Payment;
import java.util.Optional;

/**
 * Locks an invoice row for the current transaction and admits its change only while it is {@code OPEN} and has no
 * payment in progress.
 */
public class InvoicePaymentGuard {

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;

    public InvoicePaymentGuard(InvoiceRepository invoices, PaymentRepository payments) {
        this.invoices = invoices;
        this.payments = payments;
    }

    public Invoice lock(String invoiceId) {
        return invoices.lockById(invoiceId).orElseThrow(() -> BillingException.notFound(invoiceId));
    }

    public void requireChangeable(Invoice invoice) {
        if (invoice.status() != InvoiceStatus.OPEN) {
            throw BillingException.unprocessable("INVOICE_NOT_OPEN", invoice.status().name());
        }
        Optional<Payment> inProgress = payments.findPendingByInvoice(invoice.id());
        if (inProgress.isPresent()) {
            throw BillingException.conflict("PAYMENT_IN_PROGRESS", inProgress.get().id());
        }
    }
}
