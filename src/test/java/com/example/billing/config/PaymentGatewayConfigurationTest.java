package com.example.billing.config;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.adapter.gateway.GatewayStub;
import com.example.billing.adapter.gateway.GatewayStub.Reply;
import com.example.billing.application.ChargeRequest;
import com.example.billing.application.GatewayCalls;
import com.example.billing.application.GatewayResponse;
import com.example.billing.application.PaymentGateway;
import com.example.billing.domain.Money;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-infra-errors")
class PaymentGatewayConfigurationTest {

    private static final GatewayStub STUB = GatewayStub.start();
    private static final ChargeRequest REQUEST = new ChargeRequest("pay-id-1", "inv-1", Money.parse("120.50"));

    private final PaymentGatewayConfiguration configuration = new PaymentGatewayConfiguration();
    private final GatewayProperties properties = new GatewayProperties(STUB.baseUrl(), Duration.ofMillis(500),
            Duration.ofMillis(300), 2, Duration.ofMillis(10), "EUR", "secret", Duration.ofMinutes(5));

    @BeforeEach
    void resetStub() {
        STUB.reset();
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @Test
    @DisplayName("AC-33: the gateway client takes connect-timeout, read-timeout, base-url and currency from the settings")
    void clientUsesSettings() {
        try (HttpClient httpClient = configuration.paymentGatewayHttpClient(properties)) {
            PaymentGateway gateway = configuration.paymentGateway(httpClient, properties);

            assertEquals(Optional.of(Duration.ofMillis(500)), httpClient.connectTimeout());
            assertEquals(HttpClient.Version.HTTP_1_1, httpClient.version());
            assertThat(gateway.charge(REQUEST)).isInstanceOf(GatewayResponse.Answered.class);
            assertThat(STUB.requests(CHARGE).get(0).body()).contains("\"currency\":\"EUR\"");

            STUB.script(CHARGE, Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)).delayed(Duration.ofSeconds(1)));
            long started = System.nanoTime();
            assertEquals(GatewayResponse.unavailable(), gateway.charge(REQUEST));
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(900));
        }
    }

    @Test
    @DisplayName("AC-33: gateway calls follow max-attempts of the settings")
    void callsFollowMaxAttempts() {
        STUB.script(CHARGE, Reply.of(503, ""));
        try (HttpClient httpClient = configuration.paymentGatewayHttpClient(properties)) {
            GatewayCalls calls = configuration.gatewayCalls(configuration.paymentGateway(httpClient, properties),
                    properties);

            Payment payment = new Payment("pay-id-1", "inv-1", "acc-1", "pay-1", Money.parse("120.50"), Money.ZERO,
                    PaymentStatus.PENDING, null, null, 0, Instant.EPOCH, Instant.EPOCH);
            assertEquals(2, calls.charge(payment).attempts());
            assertEquals(2, STUB.requests(CHARGE).size());
        }
    }
}
