package com.example.billing.application;

import com.example.billing.domain.GatewayEvent;
import java.time.Instant;

public interface GatewayEventRepository {

    /**
     * Stores an accepted webhook event; returns {@code false} when an event with this {@code eventId} is already stored.
     */
    boolean insertIfAbsent(GatewayEvent event, Instant receivedAt);
}
