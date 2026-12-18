package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.SECRET;
import static com.example.billing.application.PaymentTestFixture.T0;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class WebhookServiceTest {

    private static final Instant OCCURRED_AT = Instant.parse("2027-03-10T11:59:00Z");

    private final PaymentTestFixture fx = new PaymentTestFixture();
    private final Invoice invoice = fx.openInvoice();
    private final Payment pending = pendingPayment(invoice);

    @Test
    @DisplayName("AC-17: charge.succeeded pays the PENDING payment and the invoice at occurredAt")
    void succeededEventPaysInvoice() {
        WebhookReceipt receipt = deliver(WebhookSigner.succeeded("evt_1", pending.id()));

        assertEquals(new WebhookReceipt("evt_1", WebhookOutcome.APPLIED), receipt);
        Payment paid = fx.payments.findById(pending.id()).orElseThrow();
        assertEquals(PaymentStatus.SUCCEEDED, paid.status());
        assertEquals("ch_9", paid.chargeId());
        assertEquals(T0, paid.updatedAt());
        assertEquals(3, paid.attempts());
        assertEquals(InvoiceStatus.PAID, fx.invoice(invoice.id()).status());
        assertEquals(OCCURRED_AT, fx.invoice(invoice.id()).paidAt());
        assertEquals("2027-03-10T11:59:00Z", fx.outbox.events().get(0).payload().get("paidAt"));
        assertEquals("PAYMENT_SUCCEEDED", fx.billing.auditService.listByEntity("PAYMENT", pending.id()).get(0)
                .eventType());
        assertEquals(T0, fx.gatewayEvents.receivedAt("evt_1"));
    }

    @Test
    @DisplayName("AC-17: charge.declined fails the PENDING payment with the decline code and keeps the invoice OPEN")
    void declinedEventFailsPayment() {
        WebhookReceipt receipt = deliver(WebhookSigner.event("evt_1", "charge.declined", pending.id(), "card_declined"));

        assertEquals(WebhookOutcome.APPLIED, receipt.outcome());
        Payment failed = fx.payments.findById(pending.id()).orElseThrow();
        assertEquals(PaymentStatus.FAILED, failed.status());
        assertEquals("DECLINED:card_declined", failed.failureReason());
        assertEquals("ch_9", failed.chargeId());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertEquals("PAYMENT_FAILED", fx.outbox.events().get(0).eventType());
    }

    @Tag("risk-replay")
    @Tag("risk-state")
    @Test
    @DisplayName("AC-18: a repeated event is DUPLICATE, an unknown payment is UNKNOWN_PAYMENT, a closed one ALREADY_FINAL")
    void repeatedAndUnmatchedEvents() {
        String first = WebhookSigner.succeeded("evt_1", pending.id());
        deliver(first);
        Payment paid = fx.payments.findById(pending.id()).orElseThrow();
        int outboxRows = fx.outbox.events().size();

        assertEquals(WebhookOutcome.DUPLICATE, deliver(first).outcome());
        assertEquals(WebhookOutcome.UNKNOWN_PAYMENT, deliver(WebhookSigner.succeeded("evt_2", "unknown-1")).outcome());
        assertEquals(WebhookOutcome.DUPLICATE, deliver(WebhookSigner.succeeded("evt_2", "unknown-1")).outcome());
        String closed = WebhookSigner.event("evt_3", "charge.declined", pending.id(), null);
        assertEquals(WebhookOutcome.ALREADY_FINAL, deliver(closed).outcome());
        assertEquals(WebhookOutcome.DUPLICATE, deliver(closed).outcome());

        assertEquals(paid, fx.payments.findById(pending.id()).orElseThrow());
        assertEquals(outboxRows, fx.outbox.events().size());
        assertEquals(1, fx.billing.auditService.listByEntity("PAYMENT", pending.id()).size());
    }

    @ParameterizedTest(name = "[{0}] -> {1}")
    @CsvSource(delimiter = '|', value = {
        "not json|body",
        "[]|body",
        "''|body",
        "null|body",
        "{}|eventId",
        "{\"eventId\":\"  \"}|eventId",
        "{\"eventId\":\"e\"}|type",
        "{\"eventId\":\"e\",\"type\":\"charge.refunded\"}|type",
        "{\"eventId\":\"e\",\"type\":\"charge.succeeded\"}|chargeId",
        "{\"eventId\":\"e\",\"type\":\"charge.succeeded\",\"chargeId\":\"\"}|chargeId",
        "{\"eventId\":\"e\",\"type\":\"charge.succeeded\",\"chargeId\":\"c\"}|merchantReference",
        "{\"eventId\":\"e\",\"type\":\"charge.succeeded\",\"chargeId\":\"c\",\"merchantReference\":\"m\"}|occurredAt",
        "{\"eventId\":\"e\",\"type\":\"charge.succeeded\",\"chargeId\":\"c\",\"merchantReference\":\"m\",\"occurredAt\":\"2027-03-10\"}|occurredAt",
        "{\"eventId\":5,\"type\":\"charge.succeeded\"}|eventId"
    })
    @DisplayName("AC-16: an unreadable body or a missing field in the order eventId, type, chargeId, merchantReference, occurredAt is VALIDATION")
    void invalidBody(String body, String field) {
        BillingException refusal = assertThrows(BillingException.class, () -> deliver(body));

        assertEquals("VALIDATION", refusal.code());
        assertEquals(field, refusal.detail());
        assertFalse(fx.gatewayEvents.contains("e"));
    }

    @Tag("risk-storage")
    @Tag("risk-input-cost")
    @Test
    @DisplayName("AC-16: an eventId of 201 characters, an occurredAt of 10000 characters and a long declineCode are VALIDATION")
    void oversizedFields() {
        String longId = WebhookSigner.succeeded("e".repeat(201), pending.id());
        String longTime = WebhookSigner.succeeded("evt_1", pending.id()).replace("2027-03-10T11:59:00Z", "9".repeat(10_000));
        String longCode = WebhookSigner.event("evt_1", "charge.declined", pending.id(), "d".repeat(201));

        assertEquals("eventId", assertThrows(BillingException.class, () -> deliver(longId)).detail());
        assertEquals("occurredAt", assertThrows(BillingException.class, () -> deliver(longTime)).detail());
        assertEquals("declineCode", assertThrows(BillingException.class, () -> deliver(longCode)).detail());
        assertEquals(WebhookOutcome.APPLIED, deliver(WebhookSigner.succeeded("e".repeat(200), pending.id())).outcome());
    }

    @Test
    @DisplayName("AC-16: an absent, null or empty declineCode is accepted; unknown fields are ignored")
    void optionalDeclineCode() {
        String withoutCode = "{\"eventId\":\"evt_1\",\"type\":\"charge.declined\",\"chargeId\":\"ch_9\",\"merchantReference\":\""
                + pending.id() + "\",\"occurredAt\":\"2027-03-10T11:59:00Z\",\"extra\":{\"a\":1}}";

        assertEquals(WebhookOutcome.APPLIED, deliver(withoutCode).outcome());
        assertEquals("DECLINED:", fx.payments.findById(pending.id()).orElseThrow().failureReason());
        assertEquals(WebhookOutcome.UNKNOWN_PAYMENT,
                deliver(WebhookSigner.event("evt_2", "charge.declined", "other", "")).outcome());
    }

    @Test
    @DisplayName("AC-14: after a 401 nothing is stored; the same delivery with a valid signature is APPLIED")
    void refusedDeliveryIsNotStored() {
        String body = WebhookSigner.succeeded("evt_1", pending.id());

        assertThrows(BillingException.class, () -> fx.webhookService.receive(
                WebhookSigner.header("other-secret", WebhookSigner.T0_SECONDS, body), bytes(body)));
        assertThrows(BillingException.class, () -> fx.webhookService.receive(null, bytes("not json")));

        assertFalse(fx.gatewayEvents.contains("evt_1"));
        assertEquals(PaymentStatus.PENDING, fx.payments.findById(pending.id()).orElseThrow().status());
        assertEquals(WebhookOutcome.APPLIED, deliver(body).outcome());
    }

    @Test
    @DisplayName("AC-15: a body with spaces, line breaks and another key order is checked byte for byte")
    void rawBodyIsSigned() {
        String pretty = "{\n  \"type\" : \"charge.succeeded\",\n  \"eventId\" : \"evt_1\",\n  \"chargeId\" : \"ch_9\",\n"
                + "  \"merchantReference\" : \"" + pending.id() + "\",\n  \"occurredAt\" : \"2027-03-10T11:59:00Z\"\n}";
        String compact = pretty.replace("\n", "").replace(" ", "");

        BillingException compactSigned = assertThrows(BillingException.class,
                () -> fx.webhookService.receive(WebhookSigner.header(compact), bytes(pretty)));

        assertEquals("v1", compactSigned.detail());
        assertEquals(WebhookOutcome.APPLIED, deliver(pretty).outcome());
    }

    @Test
    @DisplayName("AC-41: the secret and the signature appear neither in the output nor in refusals")
    void secretAndSignatureStayOutOfOutput(CapturedOutput output) {
        String body = WebhookSigner.succeeded("evt_1", pending.id());
        String header = WebhookSigner.header(body);
        String forged = WebhookSigner.header("other-secret", WebhookSigner.T0_SECONDS, body);

        BillingException refusal = assertThrows(BillingException.class,
                () -> fx.webhookService.receive(forged, bytes(body)));
        fx.webhookService.receive(header, bytes(body));

        List<String> secrets = List.of(SECRET, header.substring(header.indexOf("v1=") + 3),
                forged.substring(forged.indexOf("v1=") + 3));
        for (String secret : secrets) {
            assertThat(output.getAll()).doesNotContain(secret);
            assertThat(refusal.getMessage()).doesNotContain(secret);
            assertThat(fx.outbox.events().toString()).doesNotContain(secret);
            assertThat(fx.billing.auditService.listByEntity("PAYMENT", pending.id()).toString())
                    .doesNotContain(secret);
        }
        assertEquals("INVALID_SIGNATURE: v1", refusal.getMessage());
        assertTrue(fx.gatewayEvents.contains("evt_1"));
    }

    private WebhookReceipt deliver(String body) {
        return fx.webhookService.receive(WebhookSigner.header(body), bytes(body));
    }

    private Payment pendingPayment(Invoice target) {
        fx.gateway.scriptCharges(GatewayResponse.unavailable());
        return fx.pay(target, "pay-1");
    }

    private static byte[] bytes(String body) {
        return body.getBytes(StandardCharsets.UTF_8);
    }
}
