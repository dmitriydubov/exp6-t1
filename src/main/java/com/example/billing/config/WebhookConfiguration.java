package com.example.billing.config;

import com.example.billing.adapter.gateway.JacksonWebhookPayloadParser;
import com.example.billing.application.GatewayEventRepository;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PaymentSettlement;
import com.example.billing.application.WebhookIntake;
import com.example.billing.application.WebhookService;
import com.example.billing.application.WebhookSettings;
import com.example.billing.application.WebhookSignature;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the payment gateway webhook: signature check, body parser and the transactional intake.
 */
@Configuration
public class WebhookConfiguration {

    @Bean
    public WebhookIntake webhookIntake(
            GatewayEventRepository events,
            PaymentRepository payments,
            PaymentSettlement settlement,
            Clock clock
    ) {
        return new WebhookIntake(events, payments, settlement, clock);
    }

    @Bean
    public WebhookService webhookService(GatewayProperties properties, WebhookIntake intake, Clock clock) {
        WebhookSettings settings = new WebhookSettings(properties.webhookSecret(), properties.signatureTolerance());
        return new WebhookService(new WebhookSignature(settings, clock),
                new JacksonWebhookPayloadParser(JsonMapper.builder().build()), intake);
    }
}
