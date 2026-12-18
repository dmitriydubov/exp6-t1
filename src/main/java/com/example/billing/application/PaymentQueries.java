package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.util.List;

/**
 * Reads payments and their refunds; identifiers are validated and unknown ones answer {@code NOT_FOUND}.
 */
public class PaymentQueries {

    private final InvoiceService invoices;
    private final PaymentRepository payments;
    private final RefundRepository refunds;

    public PaymentQueries(InvoiceService invoices, PaymentRepository payments, RefundRepository refunds) {
        this.invoices = invoices;
        this.payments = payments;
        this.refunds = refunds;
    }

    public Payment getPayment(String rawPaymentId) {
        String id = InputValidator.requireKey(rawPaymentId, "paymentId");
        return payments.findById(id).orElseThrow(() -> BillingException.notFound(id));
    }

    public List<Payment> listByInvoice(String rawInvoiceId) {
        return payments.findByInvoice(invoices.getById(rawInvoiceId).id());
    }

    public List<Refund> listRefunds(String rawPaymentId) {
        return refunds.findByPayment(getPayment(rawPaymentId).id());
    }
}
