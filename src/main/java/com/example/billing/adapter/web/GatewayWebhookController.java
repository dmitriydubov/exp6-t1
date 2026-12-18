package com.example.billing.adapter.web;

import com.example.billing.application.WebhookReceipt;
import com.example.billing.application.WebhookService;
import java.util.Objects;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoint for charge events of the payment gateway; the raw body reaches the signature check unparsed.
 */
@RestController
public class GatewayWebhookController {

    private static final byte[] NO_BODY = new byte[0];

    private final WebhookService webhooks;

    public GatewayWebhookController(WebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @PostMapping("/api/payment-gateway/webhooks")
    public WebhookAckView receive(
            @RequestHeader(name = "Gateway-Signature", required = false) String signature,
            @RequestBody(required = false) byte[] body
    ) {
        WebhookReceipt receipt = webhooks.receive(signature, Objects.requireNonNullElse(body, NO_BODY));
        return new WebhookAckView(receipt.eventId(), receipt.outcome().name());
    }
}
