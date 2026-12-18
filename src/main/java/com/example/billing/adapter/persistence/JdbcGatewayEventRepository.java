package com.example.billing.adapter.persistence;

import com.example.billing.application.GatewayEventRepository;
import com.example.billing.domain.GatewayEvent;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Relational store of accepted payment gateway webhook events, unique by {@code event_id}.
 */
public class JdbcGatewayEventRepository implements GatewayEventRepository {

    private final JdbcClient jdbc;

    public JdbcGatewayEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(GatewayEvent event, Instant receivedAt) {
        return JdbcRepositorySupport.tryInsertRow(
                jdbc,
                "payment_gateway_events",
                "event_id, event_type, merchant_reference, charge_id, occurred_at, received_at",
                event.eventId(),
                event.type().wireName(),
                event.merchantReference(),
                event.chargeId(),
                JdbcRepositorySupport.toUtc(event.occurredAt()),
                JdbcRepositorySupport.toUtc(receivedAt)
        );
    }
}
