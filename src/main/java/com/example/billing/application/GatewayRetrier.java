package com.example.billing.application;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Repeats a gateway call after transient failures with exponential backoff, up to the attempt limit.
 */
public class GatewayRetrier {

    private final RetryPolicy policy;
    private final RetryPause pause;

    public GatewayRetrier(RetryPolicy policy, RetryPause pause) {
        this.policy = policy;
        this.pause = pause;
    }

    public <T> GatewayCallResult<T> call(Supplier<GatewayResponse<T>> operation) {
        GatewayCallResult<T> result = new GatewayCallResult<>(operation.get(), 1);
        while (shouldRetry(result)) {
            result = new GatewayCallResult<>(operation.get(), result.attempts() + 1);
        }
        return result;
    }

    private boolean shouldRetry(GatewayCallResult<?> result) {
        return result.response().isTransient()
                && result.attempts() < policy.maxAttempts()
                && pause.await(backoffAfter(result.attempts()));
    }

    private Duration backoffAfter(int callsMade) {
        return policy.initialBackoff().multipliedBy(1L << (callsMade - 1));
    }
}
