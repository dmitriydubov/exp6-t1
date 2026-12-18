package com.example.billing.adapter.persistence;

import com.example.billing.application.RefundRepository;
import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundIntent;
import com.example.billing.domain.RefundStatus;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Relational persistence adapter for payment refunds; lists follow the write order {@code seq}.
 */
public class JdbcRefundRepository extends JdbcOperationRepository<Refund> implements RefundRepository {

    private static final String COLUMNS = "id, payment_id, idempotency_key, amount, status, gateway_refund_id, "
            + "failure_reason, created_at, updated_at";
    private static final String SELECT = "SELECT " + COLUMNS + " FROM refunds";
    private static final OperationQueries QUERIES = new OperationQueries(
            SELECT + " WHERE id = :id",
            SELECT + " WHERE payment_id = :parentId AND idempotency_key = :key",
            SELECT + " WHERE payment_id = :parentId ORDER BY seq ASC",
            SELECT + " WHERE status = 'PENDING' AND created_at <= :cutoff ORDER BY seq ASC LIMIT :limit");
    private static final String PENDING_SUM =
            "SELECT COALESCE(SUM(amount), 0) FROM refunds WHERE payment_id = :paymentId AND status = 'PENDING'";
    private static final String SETTLE = "UPDATE refunds SET status = :status, gateway_refund_id = :gatewayRefundId, "
            + "failure_reason = :failureReason, updated_at = :updatedAt WHERE id = :id AND status = 'PENDING'";

    public JdbcRefundRepository(JdbcClient jdbc) {
        super(jdbc, QUERIES);
    }

    @Override
    public void insert(Refund refund) {
        JdbcRepositorySupport.insertRow(jdbc, "refunds", COLUMNS, refund.id(), refund.paymentId(),
                refund.idempotencyKey(), refund.amount().asBigDecimal(), refund.status().name(),
                refund.gatewayRefundId(), refund.failureReason(), JdbcRepositorySupport.toUtc(refund.createdAt()),
                JdbcRepositorySupport.toUtc(refund.updatedAt()));
    }

    @Override
    public List<Refund> findByPayment(String paymentId) {
        return findByParent(paymentId);
    }

    @Override
    public Money sumPending(String paymentId) {
        return Money.ofDecimal(jdbc.sql(PENDING_SUM).param("paymentId", paymentId).query(BigDecimal.class).single());
    }

    @Override
    public boolean updateFromPending(Refund next) {
        return JdbcRepositorySupport.execute(jdbc, SETTLE, JdbcRepositorySupport.params(
                "status", next.status().name(), "gatewayRefundId", next.gatewayRefundId(),
                "failureReason", next.failureReason(), "updatedAt", JdbcRepositorySupport.toUtc(next.updatedAt()),
                "id", next.id())) == 1;
    }

    @Override
    protected Refund map(ResultSet rs) throws SQLException {
        RefundIntent intent = new RefundIntent(rs.getString("payment_id"), rs.getString("idempotency_key"),
                Money.ofDecimal(rs.getBigDecimal("amount")));
        return new Refund(rs.getString("id"), intent, RefundStatus.valueOf(rs.getString("status")),
                rs.getString("gateway_refund_id"), rs.getString("failure_reason"),
                JdbcRepositorySupport.readInstant(rs, "created_at"), JdbcRepositorySupport.readInstant(rs, "updated_at"));
    }
}
