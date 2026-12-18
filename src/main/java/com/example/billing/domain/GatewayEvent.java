package com.example.billing.domain;

import java.time.Instant;
import java.util.Optional;

/**
 * Validated charge event of the payment gateway; {@code merchantReference} is the payment identifier.
 */
public record GatewayEvent(
        String eventId,
        GatewayEventType type,
        String chargeId,
        String merchantReference,
        Instant occurredAt,
        Optional<String> declineCode
) {

    public ChargeVerdict verdict() {
        return switch (type) {
            case CHARGE_SUCCEEDED -> ChargeVerdict.paid(chargeId);
            case CHARGE_DECLINED -> ChargeVerdict.declined(chargeId, declineCode.orElse(""));
        };
    }
}
