package com.example.billing.application;

import com.example.billing.domain.GatewayEvent;
import com.example.billing.domain.Payment;
import java.time.Clock;
import org.springframework.transaction.annotation.Transactional;

/**
 * Accepts a verified webhook event in one transaction: stores it by {@code eventId}, then settles the payment it names.
 */
public class WebhookIntake {

    private final GatewayEventRepository events;
    private final PaymentRepository payments;
    private final PaymentSettlement settlement;
    private final Clock clock;

    public WebhookIntake(
            GatewayEventRepository events,
            PaymentRepository payments,
            PaymentSettlement settlement,
            Clock clock
    ) {
        this.events = events;
        this.payments = payments;
        this.settlement = settlement;
        this.clock = clock;
    }

    @Transactional
    public WebhookOutcome accept(GatewayEvent event) {
        if (!events.insertIfAbsent(event, clock.instant())) {
            return WebhookOutcome.DUPLICATE;
        }
        return payments.findById(event.merchantReference())
                .map(known -> settle(known, event))
                .orElse(WebhookOutcome.UNKNOWN_PAYMENT);
    }

    private WebhookOutcome settle(Payment known, GatewayEvent event) {
        return settlement.settle(known, event.verdict(), event.occurredAt())
                .map(settled -> WebhookOutcome.APPLIED)
                .orElse(WebhookOutcome.ALREADY_FINAL);
    }
}
