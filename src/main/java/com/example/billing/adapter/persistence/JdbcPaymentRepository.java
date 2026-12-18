package com.example.billing.adapter.persistence;

import com.example.billing.application.PaymentRepository;
import com.example.billing.domain.Money;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Relational persistence adapter for gateway payments; lists follow the write order {@code seq}.
 */
public class JdbcPaymentRepository implements PaymentRepository {

    private static final String SELECT = "SELECT id, invoice_id, account_id, idempotency_key, amount, refunded_amount, "
            + "status, charge_id, failure_reason, attempts, created_at, updated_at FROM payments";

    private final JdbcClient jdbc;

    public JdbcPaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Payment payment) {
        String sql = "INSERT INTO payments (id, invoice_id, account_id, idempotency_key, amount, refunded_amount, status, "
                + "charge_id, failure_reason, attempts, created_at, updated_at) VALUES (:id, :invoiceId, :accountId, "
                + ":key, :amount, :refundedAmount, :status, :chargeId, :failureReason, :attempts, :createdAt, :updatedAt)";
        Map<String, Object> values = stateParams(payment);
        values.putAll(JdbcRepositorySupport.params(
                "invoiceId", payment.invoiceId(),
                "accountId", payment.accountId(),
                "key", payment.idempotencyKey(),
                "amount", payment.amount().asBigDecimal(),
                "createdAt", JdbcRepositorySupport.toUtc(payment.createdAt())));
        JdbcRepositorySupport.execute(jdbc, sql, values);
    }

    @Override
    public Optional<Payment> findById(String id) {
        return JdbcRepositorySupport.queryOptional(jdbc, SELECT + " WHERE id = :id", Map.of("id", id),
                JdbcPaymentRepository::mapPayment);
    }

    @Override
    public Optional<Payment> lockById(String id) {
        return JdbcRepositorySupport.queryOptional(jdbc, SELECT + " WHERE id = :id FOR UPDATE", Map.of("id", id),
                JdbcPaymentRepository::mapPayment);
    }

    @Override
    public Optional<Payment> findByIdempotencyKey(String invoiceId, String idempotencyKey) {
        String sql = SELECT + " WHERE invoice_id = :invoiceId AND idempotency_key = :key";
        return JdbcRepositorySupport.queryOptional(jdbc, sql,
                JdbcRepositorySupport.params("invoiceId", invoiceId, "key", idempotencyKey),
                JdbcPaymentRepository::mapPayment);
    }

    @Override
    public Optional<Payment> findPendingByInvoice(String invoiceId) {
        String sql = SELECT + " WHERE invoice_id = :invoiceId AND status = 'PENDING' ORDER BY seq ASC LIMIT 1";
        return JdbcRepositorySupport.queryOptional(jdbc, sql, Map.of("invoiceId", invoiceId),
                JdbcPaymentRepository::mapPayment);
    }

    @Override
    public List<Payment> findByInvoice(String invoiceId) {
        return JdbcRepositorySupport.queryList(jdbc, SELECT + " WHERE invoice_id = :invoiceId ORDER BY seq ASC",
                Map.of("invoiceId", invoiceId), JdbcPaymentRepository::mapPayment);
    }

    @Override
    public List<Payment> findStuckPending(Instant createdAtOrBefore, int limit) {
        String sql = SELECT + " WHERE status = 'PENDING' AND created_at <= :cutoff ORDER BY seq ASC LIMIT :limit";
        return JdbcRepositorySupport.queryList(jdbc, sql,
                JdbcRepositorySupport.params("cutoff", JdbcRepositorySupport.toUtc(createdAtOrBefore), "limit", limit),
                JdbcPaymentRepository::mapPayment);
    }

    @Override
    public boolean updateFromPending(Payment next) {
        String sql = "UPDATE payments SET status = :status, charge_id = :chargeId, failure_reason = :failureReason, "
                + "attempts = :attempts, updated_at = :updatedAt WHERE id = :id AND status = 'PENDING'";
        return JdbcRepositorySupport.execute(jdbc, sql, stateParams(next)) == 1;
    }

    @Override
    public void updateRefunded(Payment refunded) {
        String sql = "UPDATE payments SET refunded_amount = :refundedAmount, status = :status, updated_at = :updatedAt "
                + "WHERE id = :id";
        JdbcRepositorySupport.execute(jdbc, sql, stateParams(refunded));
    }

    private static Map<String, Object> stateParams(Payment payment) {
        return JdbcRepositorySupport.params(
                "id", payment.id(),
                "refundedAmount", payment.refundedAmount().asBigDecimal(),
                "status", payment.status().name(),
                "chargeId", payment.chargeId(),
                "failureReason", payment.failureReason(),
                "attempts", payment.attempts(),
                "updatedAt", JdbcRepositorySupport.toUtc(payment.updatedAt()));
    }

    private static Payment mapPayment(ResultSet rs) throws SQLException {
        return new Payment(
                rs.getString("id"),
                rs.getString("invoice_id"),
                rs.getString("account_id"),
                rs.getString("idempotency_key"),
                Money.ofDecimal(rs.getBigDecimal("amount")),
                Money.ofDecimal(rs.getBigDecimal("refunded_amount")),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getString("charge_id"),
                rs.getString("failure_reason"),
                rs.getInt("attempts"),
                JdbcRepositorySupport.readInstant(rs, "created_at"),
                JdbcRepositorySupport.readInstant(rs, "updated_at")
        );
    }
}
