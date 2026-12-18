package com.example.billing.adapter.scheduling;

import com.example.billing.application.OutboxPublisher;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Background publication of the transactional outbox.
 */
public class OutboxPublishingJob {

    private final OutboxPublisher publisher;

    public OutboxPublishingJob(OutboxPublisher publisher) {
        this.publisher = publisher;
    }

    @Scheduled(fixedDelayString = "${billing.outbox.publish-interval}")
    public void run() {
        publisher.publishPending();
    }
}
