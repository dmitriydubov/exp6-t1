package com.example.billing.application;

import java.time.Duration;

/**
 * At most {@code maxAttempts} gateway calls per operation; the pause before call {@code n + 1} is
 * {@code initialBackoff * 2^(n - 1)}.
 */
public record RetryPolicy(int maxAttempts, Duration initialBackoff) {
}
