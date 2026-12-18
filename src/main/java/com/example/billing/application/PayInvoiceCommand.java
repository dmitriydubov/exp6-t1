package com.example.billing.application;

public record PayInvoiceCommand(String invoiceId, String idempotencyKey) {
}
