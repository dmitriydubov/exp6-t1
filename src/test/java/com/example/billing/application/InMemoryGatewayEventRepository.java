package com.example.billing.application;

import com.example.billing.domain.GatewayEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Accepted webhook events in memory, unique by event id.
 */
public final class InMemoryGatewayEventRepository implements GatewayEventRepository {

    private final Map<String, Instant> receivedAt = new LinkedHashMap<>();

    @Override
    public boolean insertIfAbsent(GatewayEvent event, Instant at) {
        return receivedAt.putIfAbsent(event.eventId(), at) == null;
    }

    public boolean contains(String eventId) {
        return receivedAt.containsKey(eventId);
    }

    public Instant receivedAt(String eventId) {
        return receivedAt.get(eventId);
    }
}
