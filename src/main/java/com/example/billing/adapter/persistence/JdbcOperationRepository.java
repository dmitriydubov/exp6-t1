package com.example.billing.adapter.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Reads of gateway operations stored with an idempotency key under a parent row and a {@code PENDING} status: by
 * identifier, by key, by parent in write order and the stuck ones for reconciliation.
 *
 * @param <T> the operation record
 */
public abstract class JdbcOperationRepository<T> {

    protected final JdbcClient jdbc;
    private final OperationQueries queries;

    protected JdbcOperationRepository(JdbcClient jdbc, OperationQueries queries) {
        this.jdbc = jdbc;
        this.queries = queries;
    }

    protected abstract T map(ResultSet rs) throws SQLException;

    public Optional<T> findById(String id) {
        return one(queries.byId(), Map.of("id", id));
    }

    public Optional<T> findByIdempotencyKey(String parentId, String idempotencyKey) {
        return one(queries.byKey(), Map.of("parentId", parentId, "key", idempotencyKey));
    }

    public List<T> findStuckPending(Instant createdAtOrBefore, int limit) {
        return JdbcRepositorySupport.queryList(jdbc, queries.stuckPending(),
                Map.of("cutoff", JdbcRepositorySupport.toUtc(createdAtOrBefore), "limit", limit), this::map);
    }

    protected List<T> findByParent(String parentId) {
        return JdbcRepositorySupport.queryList(jdbc, queries.byParent(), Map.of("parentId", parentId), this::map);
    }

    protected Optional<T> one(String sql, Map<String, Object> values) {
        return JdbcRepositorySupport.queryOptional(jdbc, sql, values, this::map);
    }

    /**
     * SQL of the shared reads; parameters {@code :id}, {@code :parentId}, {@code :key}, {@code :cutoff}, {@code :limit}.
     */
    protected record OperationQueries(String byId, String byKey, String byParent, String stuckPending) {
    }
}
