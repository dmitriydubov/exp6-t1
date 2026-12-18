package com.example.billing.application;

import java.time.Duration;

/**
 * Waits between gateway calls.
 */
public interface RetryPause {

    /**
     * Returns {@code true} when the whole pause elapsed and {@code false} when the thread was interrupted.
     */
    boolean await(Duration duration);
}
