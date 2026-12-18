package com.example.billing.application;

import com.example.billing.domain.OutboxEntry;
import java.time.Clock;

/**
 * Hands unpublished outbox events to the publisher in write order and marks each one published; a publisher failure
 * stops the batch at that event, and the next run starts from it.
 */
public class OutboxPublisher {

    private static final int BATCH_SIZE = 100;

    private final OutboxRepository outbox;
    private final OutboxEventPublisher publisher;
    private final Clock clock;

    public OutboxPublisher(OutboxRepository outbox, OutboxEventPublisher publisher, Clock clock) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.clock = clock;
    }

    public void publishPending() {
        for (OutboxEntry entry : outbox.findUnpublished(BATCH_SIZE)) {
            publisher.publish(entry);
            outbox.markPublished(entry.event().id(), clock.instant());
        }
    }
}
