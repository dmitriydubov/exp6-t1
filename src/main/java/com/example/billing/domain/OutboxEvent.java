package com.example.billing.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Integration event written in the same transaction as the state change it reports; the payload is a flat JSON object.
 */
public record OutboxEvent(
        String id,
        String aggregateType,
        String aggregateId,
        String eventType,
        Map<String, String> payload,
        Instant createdAt
) {

    public OutboxEvent {
        payload = Collections.unmodifiableMap(new LinkedHashMap<>(payload));
    }
}
