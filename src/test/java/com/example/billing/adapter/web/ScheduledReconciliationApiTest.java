package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.adapter.gateway.GatewayStub.Reply;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;

@Tag("no-mutate")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        PaymentApiProperties.DATABASE + "payments-scheduled" + PaymentApiProperties.DATABASE_OPTIONS,
        PaymentApiProperties.FAST_BACKOFF,
        "billing.payments.reconcile-interval=PT0.2S",
        "billing.payments.stuck-after=PT1M"
})
@Import(PaymentTestConfiguration.class)
@DirtiesContext
class ScheduledReconciliationApiTest extends StubbedPaymentApiSupport {

    @Tag("risk-time")
    @Test
    @DisplayName("AC-22: the background reconciliation pays a stuck payment within 5 s without calling the endpoint")
    void backgroundReconciliation() {
        STUB.script(CHARGE, Reply.of(503, ""));
        InvoiceRef invoice = openInvoice();
        String paymentId = pay(invoice, "pay-1").text("id");
        STUB.script(CHARGE_LOOKUP, Reply.of(200, chargeBody("ch_7", "SUCCEEDED", null)));

        clock.set(T0.plus(Duration.ofMinutes(2)));

        await().atMost(Duration.ofSeconds(5))
                .until(() -> "SUCCEEDED".equals(get("/api/payments/" + paymentId).text("status")));
        assertEquals("PAID", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals("2027-03-10T12:02:00Z", get("/api/invoices/" + invoice.id()).text("paidAt"));
    }
}
