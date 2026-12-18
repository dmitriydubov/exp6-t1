package com.example.billing.application;

import com.example.billing.domain.Payment;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository {

    void insert(Payment payment);

    Optional<Payment> findById(String id);

    /**
     * Reads the payment and locks its row until the end of the current transaction.
     */
    Optional<Payment> lockById(String id);

    Optional<Payment> findByIdempotencyKey(String invoiceId, String idempotencyKey);

    Optional<Payment> findPendingByInvoice(String invoiceId);

    List<Payment> findByInvoice(String invoiceId);

    List<Payment> findStuckPending(Instant createdAtOrBefore, int limit);

    /**
     * Writes the outcome of a {@code PENDING} payment; returns {@code false} when the payment is no longer pending.
     */
    boolean updateFromPending(Payment next);

    void updateRefunded(Payment refunded);
}
