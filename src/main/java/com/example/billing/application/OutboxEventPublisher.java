package com.example.billing.application;

import com.example.billing.domain.OutboxEntry;

/**
 * Delivers an outbox event to other services; a failure is an exception.
 */
public interface OutboxEventPublisher {

    void publish(OutboxEntry entry);
}
