package com.example.billing.adapter.gateway;

import com.example.billing.application.BillingException;
import com.example.billing.application.RawGatewayEvent;
import com.example.billing.application.WebhookPayloadParser;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads webhook fields from a JSON object; unknown fields are ignored, a field that is absent or not a string is empty.
 */
public class JacksonWebhookPayloadParser implements WebhookPayloadParser {

    private final JsonMapper json;

    public JacksonWebhookPayloadParser(JsonMapper json) {
        this.json = json;
    }

    @Override
    public RawGatewayEvent parse(byte[] body) {
        JsonNode root = readTree(body);
        if (!root.isObject()) {
            throw BillingException.invalid("body");
        }
        return new RawGatewayEvent(
                text(root, "eventId"),
                text(root, "type"),
                text(root, "chargeId"),
                text(root, "merchantReference"),
                text(root, "occurredAt"),
                text(root, "declineCode")
        );
    }

    private JsonNode readTree(byte[] body) {
        try {
            return json.readTree(body);
        } catch (JacksonException unreadable) {
            throw BillingException.invalid("body", unreadable);
        }
    }

    private static String text(JsonNode root, String field) {
        return root.path(field).stringValue("");
    }
}
