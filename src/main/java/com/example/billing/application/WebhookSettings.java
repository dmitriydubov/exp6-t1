package com.example.billing.application;

import java.time.Duration;

/**
 * Webhook signature key and the allowed difference between the signature time and the service clock.
 */
public record WebhookSettings(String secret, Duration tolerance) {

    @Override
    public String toString() {
        return "WebhookSettings[tolerance=" + tolerance + "]";
    }
}
