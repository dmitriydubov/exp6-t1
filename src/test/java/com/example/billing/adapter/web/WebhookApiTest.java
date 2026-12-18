package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.web.PaymentFlowApiTest.assertRefusal;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.example.billing.adapter.gateway.GatewayStub.Reply;
import com.example.billing.application.WebhookSigner;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@PaymentApiTest
class WebhookApiTest extends StubbedPaymentApiSupport {

    private static final String SECRET = "local-dev-secret";
    private static final long T = WebhookSigner.T0_SECONDS;

    @BeforeEach
    void forgetAcceptedEvents() {
        jdbc.sql("DELETE FROM payment_gateway_events").update();
    }

    @Tag("risk-time")
    @Tag("risk-input-cost")
    @Test
    @DisplayName("AC-14: malformed, stale and forged signatures are 401 and change nothing; the valid delivery is then APPLIED")
    void signatureRefusals() {
        String paymentId = pendingPayment(openInvoice());
        String body = WebhookSigner.succeeded("evt_1", paymentId);
        String v1 = WebhookSigner.signature(SECRET, T, body);
        for (String header : new String[] {null, "garbage", "t=abc,v1=" + v1, "v1=" + v1 + ",t=" + T, "t=" + T,
            "t=" + T + ",v1=", "t=" + T + ", v1=" + v1}) {
            assertRefusal(deliver(header, body), 401, "INVALID_SIGNATURE", "Gateway-Signature");
        }
        for (long stale : new long[] {1_804_679_699L, 1_804_680_301L, 999_999_999_999_999_999L}) {
            assertRefusal(deliver(WebhookSigner.header(SECRET, stale, body), body), 401, "STALE_SIGNATURE", "t");
        }
        assertRefusal(deliver("t=1804679699,v1=" + v1, body), 401, "STALE_SIGNATURE", "t");
        assertRefusal(deliver(WebhookSigner.header("other-secret", T, body), body), 401, "INVALID_SIGNATURE", "v1");
        assertRefusal(deliver("t=" + T + ",v1=" + v1, body.replace("ch_9", "ch_8")), 401, "INVALID_SIGNATURE", "v1");
        assertRefusal(deliver("t=" + T + ",v1=" + v1.toUpperCase(Locale.ROOT), body), 401, "INVALID_SIGNATURE", "v1");
        assertRefusal(deliver(null, "not json"), 401, "INVALID_SIGNATURE", "Gateway-Signature");
        String longHeader = "t=" + T + ",v1=" + "f".repeat(3984);
        assertEquals(4000, longHeader.length());
        assertTimeoutPreemptively(Duration.ofSeconds(1),
                () -> assertRefusal(deliver(longHeader, body), 401, "INVALID_SIGNATURE", "Gateway-Signature"));

        assertEquals("PENDING", get("/api/payments/" + paymentId).text("status"));
        assertEquals(0, storedEvents("evt_1"));
        assertEquals("APPLIED", deliver(body).text("outcome"));
    }

    @Tag("risk-time")
    @Test
    @DisplayName("AC-14: t exactly five minutes before and after the clock with a valid signature is processed")
    void windowBoundaries() {
        String early = WebhookSigner.succeeded("evt_early", pendingPayment(openInvoice()));
        String late = WebhookSigner.succeeded("evt_late", pendingPayment(openInvoice()));

        assertEquals("APPLIED", deliver(WebhookSigner.header(SECRET, 1_804_679_700L, early), early).text("outcome"));
        assertEquals("APPLIED", deliver(WebhookSigner.header(SECRET, 1_804_680_300L, late), late).text("outcome"));
    }

    @Test
    @DisplayName("AC-15: a body with spaces, line breaks and another key order is APPLIED as signed; its compact signature is not")
    void rawBodySignature() {
        String paymentId = pendingPayment(openInvoice());
        String pretty = "{\n  \"type\" : \"charge.succeeded\",\n  \"eventId\" : \"evt_1\",\n  \"chargeId\" : \"ch_9\",\n"
                + "  \"merchantReference\" : \"" + paymentId + "\",\n  \"occurredAt\" : \"2027-03-10T11:59:00Z\"\n}";
        String compact = pretty.replace("\n", "").replace(" ", "");

        assertRefusal(deliver(WebhookSigner.header(compact), pretty), 401, "INVALID_SIGNATURE", "v1");
        assertEquals("APPLIED", deliver(pretty).text("outcome"));
    }

    @Tag("risk-storage")
    @Tag("risk-input-cost")
    @Test
    @DisplayName("AC-16: unreadable bodies and missing or invalid fields are 400 VALIDATION and are not stored")
    void invalidBodies() {
        String paymentId = pendingPayment(openInvoice());
        String valid = WebhookSigner.succeeded("evt_1", paymentId);
        assertRefusal(deliver("not json"), 400, "VALIDATION", "body");
        assertRefusal(deliver("[]"), 400, "VALIDATION", "body");
        assertRefusal(deliver(""), 400, "VALIDATION", "body");
        for (String field : List.of("eventId", "type", "chargeId", "merchantReference", "occurredAt")) {
            String without = valid.replaceFirst("\"" + field + "\":\"[^\"]*\",", "");
            assertRefusal(deliver(without), 400, "VALIDATION", field);
            String empty = valid.replaceFirst("\"" + field + "\":\"[^\"]*\"", "\"" + field + "\":\"\"");
            assertRefusal(deliver(empty), 400, "VALIDATION", field);
        }
        assertRefusal(deliver(valid.replace("charge.succeeded", "charge.refunded")), 400, "VALIDATION", "type");
        assertRefusal(deliver(valid.replace("2027-03-10T11:59:00Z", "2027-03-10")), 400, "VALIDATION", "occurredAt");
        assertRefusal(deliver(valid.replace("2027-03-10T11:59:00Z", "9".repeat(10_000))), 400, "VALIDATION",
                "occurredAt");
        assertRefusal(deliver(valid.replace("evt_1", "e".repeat(201))), 400, "VALIDATION", "eventId");
        assertEquals(0, jdbc.sql("SELECT COUNT(*) FROM payment_gateway_events").query(Integer.class).single());
        assertEquals("APPLIED", deliver(valid.replace(",\"declineCode\":null", "")).text("outcome"));
        assertEquals(1, storedEvents("evt_1"));
    }

    @Test
    @DisplayName("AC-17: charge.succeeded pays the payment and the invoice at occurredAt; charge.declined fails it")
    void appliesEvents() {
        InvoiceRef invoice = openInvoice();
        String paymentId = pendingPayment(invoice);

        ApiReply applied = deliver(WebhookSigner.succeeded("evt_1", paymentId));

        assertEquals(200, applied.status());
        assertEquals(JSON.readTree("{\"eventId\":\"evt_1\",\"outcome\":\"APPLIED\"}"), applied.json());
        ApiReply payment = get("/api/payments/" + paymentId);
        assertEquals("SUCCEEDED", payment.text("status"));
        assertEquals("ch_9", payment.text("chargeId"));
        assertEquals("2027-03-10T12:00:00Z", payment.text("updatedAt"));
        ApiReply paid = get("/api/invoices/" + invoice.id());
        assertEquals("PAID", paid.text("status"));
        assertEquals("2027-03-10T11:59:00Z", paid.text("paidAt"));
        assertEquals("2027-03-10T11:59:00Z", outboxPayload(invoice.id(), "INVOICE_PAID").get("paidAt").asString());
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));
        assertEquals(List.of("INVOICE_ISSUED", "INVOICE_PAID"), auditTypes("INVOICE", invoice.id()));

        InvoiceRef declinedInvoice = openInvoice();
        String declinedId = pendingPayment(declinedInvoice);
        ApiReply declined = deliver(WebhookSigner.event("evt_d", "charge.declined", declinedId, "card_declined"));
        assertEquals("APPLIED", declined.text("outcome"));
        ApiReply failed = get("/api/payments/" + declinedId);
        assertEquals("FAILED", failed.text("status"));
        assertEquals("DECLINED:card_declined", failed.text("failureReason"));
        assertEquals("ch_9", failed.text("chargeId"));
        assertEquals("OPEN", get("/api/invoices/" + declinedInvoice.id()).text("status"));
        assertEquals(1, outboxCount(declinedId, "PAYMENT_FAILED"));
    }

    @Tag("risk-replay")
    @Tag("risk-state")
    @Test
    @DisplayName("AC-18: a repeated event is DUPLICATE; unknown payments and closed payments are answered and remembered")
    void repeatedEvents() {
        InvoiceRef invoice = openInvoice();
        String paymentId = pendingPayment(invoice);
        String first = WebhookSigner.succeeded("evt_1", paymentId);
        deliver(first);
        ApiReply before = get("/api/payments/" + paymentId);

        assertEquals("DUPLICATE", deliver(first).text("outcome"));
        assertEquals("UNKNOWN_PAYMENT", deliver(WebhookSigner.succeeded("evt_2", "unknown-1")).text("outcome"));
        assertEquals("DUPLICATE", deliver(WebhookSigner.succeeded("evt_2", "unknown-1")).text("outcome"));
        String closed = WebhookSigner.event("evt_3", "charge.declined", paymentId, "card_declined");
        assertEquals("ALREADY_FINAL", deliver(closed).text("outcome"));
        assertEquals("DUPLICATE", deliver(closed).text("outcome"));

        assertEquals(before.json(), get("/api/payments/" + paymentId).json());
        assertEquals(1, outboxCount(invoice.id(), "INVOICE_PAID"));
        assertEquals(0, outboxCount(paymentId, "PAYMENT_FAILED"));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));
    }

    private String pendingPayment(InvoiceRef invoice) {
        STUB.script(CHARGE, Reply.of(503, ""));
        return pay(invoice, "pay-1").text("id");
    }

    private int storedEvents(String eventId) {
        return jdbc.sql("SELECT COUNT(*) FROM payment_gateway_events WHERE event_id = :id").param("id", eventId)
                .query(Integer.class).single();
    }
}
