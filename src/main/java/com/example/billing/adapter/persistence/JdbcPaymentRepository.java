package com.example.billing.adapter.persistence;

import com.example.billing.application.PaymentRepository;
import com.example.billing.domain.Money;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Relational persistence adapter for gateway payments; lists follow the write order {@code seq}.
 */
public class JdbcPaymentRepository extends JdbcOperationRepository<Payment> implements PaymentRepository {

    private static final String SELECT = "SELECT id, invoice_id, account_id, idempotency_key, amount, refunded_amount, "
            + "status, charge_id, failure_reason, attempts, created_at, updated_at FROM payments";
    private static final OperationQueries QUERIES = new OperationQueries(
            SELECT + " WHERE id = :id",
            SELECT + " WHERE invoice_id = :parentId AND idempotency_key = :key",
            SELECT + " WHERE invoice_id = :parentId ORDER BY seq ASC",
            SELECT + " WHERE status = 'PENDING' AND created_at <= :cutoff ORDER BY seq ASC LIMIT :limit");
    private static final String LOCK_BY_ID = SELECT + " WHERE id = :id FOR UPDATE";
    private static final String PENDING_OF_INVOICE =
            SELECT + " WHERE invoice_id = :invoiceId AND status = 'PENDING' ORDER BY seq ASC LIMIT 1";
    private static final String INSERT = "INSERT INTO payments (id, invoice_id, account_id, idempotency_key, amount, "
            + "refunded_amount, status, charge_id, failure_reason, attempts, created_at, updated_at) VALUES (:id, "
            + ":invoiceId, :accountId, :key, :amount, :refundedAmount, :status, :chargeId, :failureReason, :attempts, "
            + ":createdAt, :updatedAt)";
    private static final String SETTLE = "UPDATE payments SET status = :status, charge_id = :chargeId, "
            + "failure_reason = :failureReason, attempts = :attempts, updated_at = :updatedAt "
            + "WHERE id = :id AND status = 'PENDING'";
    private static final String REFUND = "UPDATE payments SET refunded_amount = :refundedAmount, status = :status, "
            + "updated_at = :updatedAt WHERE id = :id";

    public JdbcPaymentRepository(JdbcClient jdbc) {
        super(jdbc, QUERIES);
    }

    @Override
    public void insert(Payment payment) {
        Map<String, Object> values = columns(payment);
        values.putAll(JdbcRepositorySupport.params("invoiceId", payment.invoiceId(), "accountId", payment.accountId(),
                "key", payment.idempotencyKey(), "amount", payment.amount().asBigDecimal(),
                "createdAt", JdbcRepositorySupport.toUtc(payment.createdAt())));
        JdbcRepositorySupport.execute(jdbc, INSERT, values);
    }

    @Override
    public Optional<Payment> lockById(String id) {
        return one(LOCK_BY_ID, Map.of("id", id));
    }

    @Override
    public Optional<Payment> findPendingByInvoice(String invoiceId) {
        return one(PENDING_OF_INVOICE, Map.of("invoiceId", invoiceId));
    }

    @Override
    public List<Payment> findByInvoice(String invoiceId) {
        return findByParent(invoiceId);
    }

    @Override
    public boolean updateFromPending(Payment next) {
        return JdbcRepositorySupport.execute(jdbc, SETTLE, columns(next)) == 1;
    }

    @Override
    public void updateRefunded(Payment refunded) {
        JdbcRepositorySupport.execute(jdbc, REFUND, columns(refunded));
    }

    @Override
    protected Payment map(ResultSet rs) throws SQLException {
        Money amount = Money.ofDecimal(rs.getBigDecimal("amount"));
        Money refunded = Money.ofDecimal(rs.getBigDecimal("refunded_amount"));
        return new Payment(rs.getString("id"), rs.getString("invoice_id"), rs.getString("account_id"),
                rs.getString("idempotency_key"), amount, refunded, PaymentStatus.valueOf(rs.getString("status")),
                rs.getString("charge_id"), rs.getString("failure_reason"), rs.getInt("attempts"),
                JdbcRepositorySupport.readInstant(rs, "created_at"), JdbcRepositorySupport.readInstant(rs, "updated_at"));
    }

    private static Map<String, Object> columns(Payment payment) {
        return JdbcRepositorySupport.params(
                "id", payment.id(),
                "refundedAmount", payment.refundedAmount().asBigDecimal(),
                "status", payment.status().name(),
                "chargeId", payment.chargeId(),
                "failureReason", payment.failureReason(),
                "attempts", payment.attempts(),
                "updatedAt", JdbcRepositorySupport.toUtc(payment.updatedAt()));
    }
}
