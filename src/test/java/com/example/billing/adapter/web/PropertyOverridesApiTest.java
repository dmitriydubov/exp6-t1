package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.web.PaymentFlowApiTest.assertRefusal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.adapter.gateway.GatewayStub.Reply;
import com.example.billing.application.WebhookSigner;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Tag("no-mutate")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        PaymentApiProperties.DATABASE + "payments-overrides" + PaymentApiProperties.DATABASE_OPTIONS,
        "billing.gateway.max-attempts=1",
        "billing.gateway.signature-tolerance=PT1M",
        "billing.gateway.read-timeout=PT0.3S",
        PaymentApiProperties.NO_BACKGROUND_RECONCILE
})
@Import(PaymentTestConfiguration.class)
class PropertyOverridesApiTest extends StubbedPaymentApiSupport {

    @Test
    @DisplayName("AC-33: max-attempts 1 makes one call after a transient failure")
    void singleAttempt() {
        STUB.script(CHARGE, Reply.of(503, ""));

        ApiReply reply = pay(openInvoice(), "pay-1");

        assertEquals(202, reply.status());
        assertEquals("1", reply.text("attempts"));
        assertEquals(1, STUB.requests(CHARGE).size());
    }

    @Tag("risk-time")
    @Test
    @DisplayName("AC-33: signature-tolerance PT1M makes t = T0 - 61 s stale")
    void shorterSignatureWindow() {
        String body = WebhookSigner.succeeded("evt_1", "unknown-1");

        assertRefusal(deliver(WebhookSigner.header("local-dev-secret", WebhookSigner.T0_SECONDS - 61, body), body),
                401, "STALE_SIGNATURE", "t");
        assertEquals("UNKNOWN_PAYMENT",
                deliver(WebhookSigner.header("local-dev-secret", WebhookSigner.T0_SECONDS - 60, body), body)
                        .text("outcome"));
    }

    @Tag("risk-infra-errors")
    @Test
    @DisplayName("AC-33: read-timeout PT0.3S turns a 1 s answer into a transient failure after about 0.3 s")
    void shorterReadTimeout() {
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)).delayed(Duration.ofSeconds(1)));

        long started = System.nanoTime();
        ApiReply reply = pay(openInvoice(), "pay-1");
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertEquals(202, reply.status());
        assertEquals("PENDING", reply.text("status"));
        assertThat(took).isLessThan(Duration.ofMillis(900));
    }
}
