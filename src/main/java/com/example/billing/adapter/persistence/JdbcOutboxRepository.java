package com.example.billing.adapter.persistence;

import com.example.billing.application.OutboxRepository;
import com.example.billing.domain.OutboxEntry;
import com.example.billing.domain.OutboxEvent;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Relational transactional outbox; the payload is stored as a JSON object and read back in write order {@code seq}.
 */
public class JdbcOutboxRepository implements OutboxRepository {

    private static final TypeReference<Map<String, String>> PAYLOAD_TYPE = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public JdbcOutboxRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void append(OutboxEvent event) {
        JdbcRepositorySupport.insertRow(
                jdbc,
                "outbox_events",
                "id, aggregate_type, aggregate_id, event_type, payload, created_at",
                event.id(),
                event.aggregateType(),
                event.aggregateId(),
                event.eventType(),
                json.writeValueAsString(event.payload()),
                JdbcRepositorySupport.toUtc(event.createdAt())
        );
    }

    @Override
    public List<OutboxEntry> findUnpublished(int limit) {
        String sql = "SELECT seq, id, aggregate_type, aggregate_id, event_type, payload, created_at FROM outbox_events "
                + "WHERE published_at IS NULL ORDER BY seq ASC LIMIT :limit";
        return JdbcRepositorySupport.queryList(jdbc, sql, Map.of("limit", limit), this::mapEntry);
    }

    @Override
    public void markPublished(String id, Instant publishedAt) {
        JdbcRepositorySupport.execute(jdbc,
                "UPDATE outbox_events SET published_at = :publishedAt WHERE id = :id AND published_at IS NULL",
                JdbcRepositorySupport.params("publishedAt", JdbcRepositorySupport.toUtc(publishedAt), "id", id));
    }

    private OutboxEntry mapEntry(ResultSet rs) throws SQLException {
        OutboxEvent event = new OutboxEvent(
                rs.getString("id"),
                rs.getString("aggregate_type"),
                rs.getString("aggregate_id"),
                rs.getString("event_type"),
                json.readValue(rs.getString("payload"), PAYLOAD_TYPE),
                JdbcRepositorySupport.readInstant(rs, "created_at")
        );
        return new OutboxEntry(rs.getLong("seq"), event);
    }
}
