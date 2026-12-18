package com.example.billing.config;

import com.example.billing.application.AuditService;
import com.example.billing.application.GatewayRetrier;
import com.example.billing.application.IdGenerator;
import com.example.billing.application.OutboxWriter;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PaymentSettlement;
import com.example.billing.application.ReconciliationService;
import com.example.billing.application.RefundOpening;
import com.example.billing.application.RefundRepository;
import com.example.billing.application.RefundService;
import com.example.billing.application.RefundSettlement;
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
    public RefundService refundService(
            RefundOpening opening,
            RefundSettlement settlement,
            GatewayRetrier retrier,
            PaymentGateway gateway
    ) {
        return new RefundService(opening, settlement, retrier, gateway, payments, refunds);
    }

    @Bean
    public ReconciliationService reconciliationService(
            PaymentGateway gateway,
            PaymentSettlement paymentSettlement,
            RefundSettlement refundSettlement,
            PaymentsProperties properties
    ) {
        return new ReconciliationService(payments, refunds, gateway, paymentSettlement, refundSettlement,
                properties.stuckAfter(), clock);
    }
}
