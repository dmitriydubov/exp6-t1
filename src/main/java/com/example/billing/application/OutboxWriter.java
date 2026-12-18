package com.example.billing.application;

import com.example.billing.domain.OutboxEvent;
import java.time.Clock;
import java.util.Map;

/**
 * Appends integration events to the transactional outbox of the current transaction.
 */
public class OutboxWriter {

    private final OutboxRepository outbox;
    private final IdGenerator ids;
    private final Clock clock;

    public OutboxWriter(OutboxRepository outbox, IdGenerator ids, Clock clock) {
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
    }

    public void append(String aggregateType, String aggregateId, String eventType, Map<String, String> payload) {
        outbox.append(new OutboxEvent(ids.nextId(), aggregateType, aggregateId, eventType, payload, clock.instant()));
    }
}
