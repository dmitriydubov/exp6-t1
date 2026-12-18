package com.example.billing.config;

import com.example.billing.application.AuditService;
import com.example.billing.application.GatewayCalls;
import com.example.billing.application.IdGenerator;
import com.example.billing.application.InvoicePaymentGuard;
import com.example.billing.application.InvoiceRepository;
import com.example.billing.application.InvoiceService;
import com.example.billing.application.OutboxRepository;
import com.example.billing.application.OutboxWriter;
import com.example.billing.application.PaymentJournal;
import com.example.billing.application.PaymentOpening;
import com.example.billing.application.PaymentQueries;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PaymentService;
import com.example.billing.application.PaymentSettlement;
import com.example.billing.application.RefundRepository;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the payment services: the invoice guard, opening, settlement, reads and the outbox writer.
 */
@Configuration
public class PaymentServiceConfiguration {

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final Clock clock;

    public PaymentServiceConfiguration(InvoiceRepository invoices, PaymentRepository payments, Clock clock) {
        this.invoices = invoices;
        this.payments = payments;
        this.clock = clock;
    }

    @Bean
    public InvoicePaymentGuard invoicePaymentGuard() {
        return new InvoicePaymentGuard(invoices, payments);
    }

    @Bean
    public OutboxWriter outboxWriter(OutboxRepository outbox, IdGenerator ids) {
        return new OutboxWriter(outbox, ids, clock);
    }

    @Bean
    public PaymentSettlement paymentSettlement(
            InvoicePaymentGuard guard,
            OutboxWriter outboxWriter,
            AuditService auditService
    ) {
        return new PaymentSettlement(guard, payments, new PaymentJournal(invoices, outboxWriter, auditService), clock);
    }

    @Bean
    public PaymentOpening paymentOpening(InvoicePaymentGuard guard, IdGenerator ids) {
        return new PaymentOpening(payments, guard, ids, clock);
    }

    @Bean
    public PaymentService paymentService(PaymentOpening opening, PaymentSettlement settlement, GatewayCalls gateway) {
        return new PaymentService(opening, settlement, gateway);
    }

    @Bean
    public PaymentQueries paymentQueries(InvoiceService invoiceService, RefundRepository refunds) {
        return new PaymentQueries(invoiceService, payments, refunds);
    }
}
