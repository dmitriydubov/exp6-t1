package com.example.billing.config;

import com.example.billing.application.AuditService;
import com.example.billing.application.GatewayCalls;
import com.example.billing.application.IdGenerator;
import com.example.billing.application.OutboxWriter;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PaymentSettlement;
import com.example.billing.application.ReconciliationService;
import com.example.billing.application.RefundOpening;
import com.example.billing.application.RefundRepository;
import com.example.billing.application.RefundService;
import com.example.billing.application.RefundSettlement;
import com.example.billing.application.StuckOperationResolver;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires refunds of payments and the reconciliation of stuck payments and refunds.
 */
@Configuration
public class RefundServiceConfiguration {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final Clock clock;

    public RefundServiceConfiguration(PaymentRepository payments, RefundRepository refunds, Clock clock) {
        this.payments = payments;
        this.refunds = refunds;
        this.clock = clock;
    }

    @Bean
    public RefundOpening refundOpening(IdGenerator ids) {
        return new RefundOpening(payments, refunds, ids, clock);
    }

    @Bean
    public RefundSettlement refundSettlement(OutboxWriter outboxWriter, AuditService auditService) {
        return new RefundSettlement(payments, refunds, outboxWriter, auditService, clock);
    }

    @Bean
    public RefundService refundService(RefundOpening opening, RefundSettlement settlement, GatewayCalls gateway) {
        return new RefundService(opening, settlement, gateway, refunds);
    }

    @Bean
    public ReconciliationService reconciliationService(
            GatewayCalls gateway,
            PaymentSettlement paymentSettlement,
            RefundSettlement refundSettlement,
            PaymentsProperties properties
    ) {
        StuckOperationResolver resolver = new StuckOperationResolver(gateway, paymentSettlement, refundSettlement);
        return new ReconciliationService(payments, refunds, resolver, properties.stuckAfter(), clock);
    }
}
