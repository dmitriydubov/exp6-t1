package com.example.billing.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings {@code billing.outbox.*}: the background publication period.
 */
@ConfigurationProperties("billing.outbox")
public record OutboxProperties(Duration publishInterval) {
}
