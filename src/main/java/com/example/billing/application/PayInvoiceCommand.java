package com.example.billing.application;

public record PayInvoiceCommand(String invoiceId, String idempotencyKey) {

    /**
     * Checks {@code invoiceId}, then {@code idempotencyKey}; both are keys of the service, stored trimmed.
     */
    public PaymentIntent validate() {
        return new PaymentIntent(InputValidator.requireKey(invoiceId, "invoiceId"),
                InputValidator.requireKey(idempotencyKey, "idempotencyKey"));
    }
}
