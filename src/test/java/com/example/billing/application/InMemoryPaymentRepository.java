package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Payments in memory in write order; {@link #closeBeforeNextUpdate} imitates another path closing a payment between
 * the read and the conditional update.
 */
public final class InMemoryPaymentRepository implements PaymentRepository {

    private final Map<String, Payment> rows = new LinkedHashMap<>();
    private final List<String> locked = new ArrayList<>();
    private Payment raceWinner;

    @Override
    public void insert(Payment payment) {
        if (findByIdempotencyKey(payment.invoiceId(), payment.idempotencyKey()).isPresent()) {
            throw new IllegalStateException("duplicate idempotency key " + payment.idempotencyKey());
        }
        rows.put(payment.id(), payment);
    }

    @Override
    public Optional<Payment> findById(String id) {
        return Optional.ofNullable(rows.get(id));
    }

    @Override
    public Optional<Payment> lockById(String id) {
        locked.add(id);
        return findById(id);
    }

    @Override
    public Optional<Payment> findByIdempotencyKey(String invoiceId, String idempotencyKey) {
        return rows.values().stream()
                .filter(p -> p.invoiceId().equals(invoiceId) && p.idempotencyKey().equals(idempotencyKey))
                .findAny();
    }

    @Override
    public Optional<Payment> findPendingByInvoice(String invoiceId) {
        return findByInvoice(invoiceId).stream().filter(p -> p.status() == PaymentStatus.PENDING).findAny();
    }

    @Override
    public List<Payment> findByInvoice(String invoiceId) {
        return rows.values().stream().filter(p -> p.invoiceId().equals(invoiceId)).toList();
    }

    @Override
    public List<Payment> findStuckPending(Instant createdAtOrBefore, int limit) {
        return rows.values().stream()
                .filter(p -> p.status() == PaymentStatus.PENDING && !p.createdAt().isAfter(createdAtOrBefore))
                .limit(limit)
                .toList();
    }

    @Override
    public boolean updateFromPending(Payment next) {
        if (raceWinner != null) {
            rows.put(raceWinner.id(), raceWinner);
            raceWinner = null;
            return false;
        }
        if (rows.get(next.id()).status() != PaymentStatus.PENDING) {
            return false;
        }
        rows.put(next.id(), next);
        return true;
    }

    @Override
    public void updateRefunded(Payment refunded) {
        rows.put(refunded.id(), refunded);
    }

    public void put(Payment payment) {
        rows.put(payment.id(), payment);
    }

    public void closeBeforeNextUpdate(Payment winner) {
        this.raceWinner = winner;
    }

    public List<String> lockedIds() {
        return List.copyOf(locked);
    }

    public int size() {
        return rows.size();
    }
}
