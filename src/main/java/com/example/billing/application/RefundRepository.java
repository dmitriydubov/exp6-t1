package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RefundRepository {

    void insert(Refund refund);

    Optional<Refund> findById(String id);

    Optional<Refund> findByIdempotencyKey(String paymentId, String idempotencyKey);

    List<Refund> findByPayment(String paymentId);

    Money sumPending(String paymentId);

    List<Refund> findStuckPending(Instant createdAtOrBefore, int limit);

    /**
     * Writes the outcome of a {@code PENDING} refund; returns {@code false} when the refund is no longer pending.
     */
    boolean updateFromPending(Refund next);
}
