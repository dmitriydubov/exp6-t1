package com.example.billing.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings {@code billing.payments.*}: age of a stuck {@code PENDING} record and the background reconciliation period.
 */
@ConfigurationProperties("billing.payments")
public record PaymentsProperties(Duration stuckAfter, Duration reconcileInterval) {
}
