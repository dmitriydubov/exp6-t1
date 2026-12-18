package com.example.billing.config;

import com.example.billing.adapter.outbox.LoggingOutboxEventPublisher;
import com.example.billing.adapter.scheduling.OutboxPublishingJob;
import com.example.billing.adapter.scheduling.ReconciliationJob;
import com.example.billing.application.OutboxPublisher;
import com.example.billing.application.OutboxRepository;
import com.example.billing.application.ReconciliationService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Wires the background jobs: outbox publication to the log and reconciliation of stuck payments and refunds.
 */
@Configuration
@EnableScheduling
public class PaymentJobsConfiguration {

    @Bean
    public OutboxPublisher outboxPublisher(OutboxRepository outbox, Clock clock) {
        return new OutboxPublisher(outbox, new LoggingOutboxEventPublisher(), clock);
    }

    @Bean
    public OutboxPublishingJob outboxPublishingJob(OutboxPublisher publisher) {
        return new OutboxPublishingJob(publisher);
    }

    @Bean
    public ReconciliationJob reconciliationJob(ReconciliationService reconciliation) {
        return new ReconciliationJob(reconciliation);
    }
}
