package com.example.billing.application;

import com.example.billing.domain.GatewayEvent;
import com.example.billing.domain.GatewayEventType;
import java.time.Instant;
import java.util.Optional;

/**
 * Validates webhook fields in the order {@code eventId}, {@code type}, {@code chargeId}, {@code merchantReference},
 * {@code occurredAt}, {@code declineCode}; a refusal names the first invalid field.
 */
public final class GatewayEventValidator {

    private GatewayEventValidator() {
    }

    public static GatewayEvent validate(RawGatewayEvent raw) {
        String eventId = InputValidator.requireText(raw.eventId(), "eventId");
        GatewayEventType type = requireType(raw.type());
        String chargeId = InputValidator.requireText(raw.chargeId(), "chargeId");
        String merchantReference = InputValidator.requireText(raw.merchantReference(), "merchantReference");
        Instant occurredAt = ScalarValidator.requireInstant(raw.occurredAt(), "occurredAt");
        Optional<String> declineCode = optionalText(raw.declineCode(), "declineCode");
        return new GatewayEvent(eventId, type, chargeId, merchantReference, occurredAt, declineCode);
    }

    private static GatewayEventType requireType(String raw) {
        String wireName = InputValidator.requireText(raw, "type");
        return GatewayEventType.fromWireName(wireName).orElseThrow(() -> BillingException.invalid("type"));
    }

    private static Optional<String> optionalText(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(InputValidator.requireText(raw, field));
    }
}
