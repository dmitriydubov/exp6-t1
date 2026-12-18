package com.example.billing.application;

/**
 * Reads the fields of a webhook body; a body that is not a JSON object is rejected with {@code VALIDATION body}.
 */
public interface WebhookPayloadParser {

    RawGatewayEvent parse(byte[] body);
}
