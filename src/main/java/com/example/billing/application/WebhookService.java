package com.example.billing.application;

import com.example.billing.domain.GatewayEvent;

/**
 * Receives a gateway webhook: the signature is checked over the raw body before the body is parsed.
 */
public class WebhookService {

    private final WebhookSignature signature;
    private final WebhookPayloadParser parser;
    private final WebhookIntake intake;

    public WebhookService(WebhookSignature signature, WebhookPayloadParser parser, WebhookIntake intake) {
        this.signature = signature;
        this.parser = parser;
        this.intake = intake;
    }

    public WebhookReceipt receive(String signatureHeader, byte[] body) {
        signature.verify(signatureHeader, body);
        GatewayEvent event = GatewayEventValidator.validate(parser.parse(body));
        return new WebhookReceipt(event.eventId(), intake.accept(event));
    }
}
