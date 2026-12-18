package com.example.billing.domain;

/**
 * Stored outbox event with its write order {@code seq}.
 */
public record OutboxEntry(long seq, OutboxEvent event) {
}
