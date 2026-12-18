package com.example.billing.application;

/**
 * Webhook body fields as received; an absent field is an empty string.
 */
public record RawGatewayEvent(
        String eventId,
        String type,
        String chargeId,
        String merchantReference,
        String occurredAt,
        String declineCode
) {
}
