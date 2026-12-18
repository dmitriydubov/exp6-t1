package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.Payment;
import java.util.Optional;

/**
 * Admits a change of an invoice only while it is {@code OPEN} and has no payment in progress.
 */
public class InvoicePaymentGuard {

    private final PaymentRepository payments;

    public InvoicePaymentGuard(PaymentRepository payments) {
        this.payments = payments;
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
