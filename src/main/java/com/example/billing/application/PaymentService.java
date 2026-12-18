package com.example.billing.application;

import com.example.billing.domain.Payment;
import java.util.List;

/**
 * Pays an invoice through the gateway: writes the payment, calls the gateway outside any transaction and records the
 * outcome; reads payments.
 */
public class PaymentService {

    private final PaymentOpening opening;
    private final PaymentSettlement settlement;
    private final GatewayRetrier retrier;
    private final PaymentGateway gateway;
    private final InvoiceRepository invoices;
    private final PaymentRepository payments;

    public PaymentService(
            PaymentOpening opening,
            PaymentSettlement settlement,
            GatewayRetrier retrier,
            PaymentGateway gateway,
            InvoiceRepository invoices,
            PaymentRepository payments
    ) {
        this.opening = opening;
        this.settlement = settlement;
        this.retrier = retrier;
        this.gateway = gateway;
        this.invoices = invoices;
        this.payments = payments;
    }

    public PaymentResult pay(PayInvoiceCommand command) {
        PaymentResult opened = opening.open(command);
        if (opened.replayed()) {
            return opened;
        }
        Payment pending = opened.payment();
        GatewayCallResult<ChargeAnswer> call = retrier.call(() -> gateway.charge(ChargeRequest.of(pending)));
        return new PaymentResult(settlement.recordCharge(pending, call), false);
    }

    public Payment getById(String rawPaymentId) {
        String id = InputValidator.requireKey(rawPaymentId, "paymentId");
        return payments.findById(id).orElseThrow(() -> BillingException.notFound(id));
    }

    public List<Payment> listByInvoice(String rawInvoiceId) {
        String id = InputValidator.requireKey(rawInvoiceId, "invoiceId");
        String invoiceId = invoices.findById(id).orElseThrow(() -> BillingException.notFound(id)).id();
        return payments.findByInvoice(invoiceId);
    }
}
