package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Refunds in memory in write order; {@link #closeBeforeNextUpdate} imitates another path closing a refund first.
 */
public final class InMemoryRefundRepository implements RefundRepository {

    private final Map<String, Refund> rows = new LinkedHashMap<>();
    private Refund raceWinner;

    @Override
    public void insert(Refund refund) {
        rows.put(refund.id(), refund);
    }

    @Override
    public Optional<Refund> findById(String id) {
        return Optional.ofNullable(rows.get(id));
    }

    @Override
    public Optional<Refund> findByIdempotencyKey(String paymentId, String idempotencyKey) {
        return rows.values().stream()
                .filter(r -> r.paymentId().equals(paymentId) && r.idempotencyKey().equals(idempotencyKey))
                .findAny();
    }

    @Override
    public List<Refund> findByPayment(String paymentId) {
        return rows.values().stream().filter(r -> r.paymentId().equals(paymentId)).toList();
    }

    @Override
    public Money sumPending(String paymentId) {
        return findByPayment(paymentId).stream()
                .filter(r -> r.status() == RefundStatus.PENDING)
                .map(Refund::amount)
                .reduce(Money.ZERO, Money::add);
    }

    @Override
    public List<Refund> findStuckPending(Instant createdAtOrBefore, int limit) {
        return rows.values().stream()
                .filter(r -> r.status() == RefundStatus.PENDING && !r.createdAt().isAfter(createdAtOrBefore))
                .limit(limit)
                .toList();
    }

    @Override
    public boolean updateFromPending(Refund next) {
        if (raceWinner != null) {
            rows.put(raceWinner.id(), raceWinner);
            raceWinner = null;
            return false;
        }
        if (rows.get(next.id()).status() != RefundStatus.PENDING) {
            return false;
        }
        rows.put(next.id(), next);
        return true;
    }

    public void put(Refund refund) {
        rows.put(refund.id(), refund);
    }

    public void closeBeforeNextUpdate(Refund winner) {
        this.raceWinner = winner;
    }

    public int size() {
        return rows.size();
    }
}
