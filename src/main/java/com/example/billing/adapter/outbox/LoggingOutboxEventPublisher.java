package com.example.billing.adapter.outbox;

import com.example.billing.application.OutboxEventPublisher;
import com.example.billing.domain.OutboxEntry;
import com.example.billing.domain.OutboxEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes outbox events to the service log; the payload holds only identifiers, codes and amounts.
 */
public class LoggingOutboxEventPublisher implements OutboxEventPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(LoggingOutboxEventPublisher.class);

    @Override
    public void publish(OutboxEntry entry) {
        OutboxEvent event = entry.event();
        LOG.info("Outbox event id={} seq={} eventType={} aggregateType={} aggregateId={} payload={}",
                event.id(), entry.seq(), event.eventType(), event.aggregateType(), event.aggregateId(),
                event.payload());
    }
}
