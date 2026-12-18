package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND_LOOKUP;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Reply;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@ShortTimeoutPaymentApiTest
class ReconciliationApiTest extends StubbedPaymentApiSupport {

    private static final Instant BEFORE_CUTOFF = Instant.parse("2027-03-10T12:14:59Z");
    private static final Instant AT_CUTOFF = Instant.parse("2027-03-10T12:15:00Z");

    @BeforeEach
    void forgetEarlierPayments() {
        jdbc.sql("DELETE FROM refunds").update();
        jdbc.sql("DELETE FROM payments").update();
    }

    @Tag("risk-time")
    @Tag("risk-order")
    @Test
    @DisplayName("AC-20: at 12:14:59 nothing is checked; at 12:15:00 a SUCCEEDED lookup pays the payment and the invoice")
    void reconcilesAtThreshold() {
        InvoiceRef invoice = openInvoice();
        String paymentId = stuckPayment(invoice);
        STUB.script(CHARGE_LOOKUP, Reply.of(200, chargeBody("ch_7", "SUCCEEDED", null)));
        clock.set(BEFORE_CUTOFF);

        assertEquals(report(0, 0, 0, 0), post("/api/payments/reconcile", "").json());
        assertEquals(0, STUB.requests(CHARGE_LOOKUP).size());

        clock.set(AT_CUTOFF);
        ApiReply run = post("/api/payments/reconcile", "");

        assertEquals(200, run.status());
        assertEquals(report(1, 1, 0, 0), run.json());
        assertEquals("merchantReference=" + paymentId, STUB.requests(CHARGE_LOOKUP).get(0).query());
        ApiReply payment = get("/api/payments/" + paymentId);
        assertEquals("SUCCEEDED", payment.text("status"));
        assertEquals("ch_7", payment.text("chargeId"));
        ApiReply paid = get("/api/invoices/" + invoice.id());
        assertEquals("PAID", paid.text("status"));
        assertEquals("2027-03-10T12:15:00Z", paid.text("paidAt"));
        assertEquals(1, outboxCount(invoice.id(), "INVOICE_PAID"));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));
        assertEquals(report(0, 0, 0, 0), post("/api/payments/reconcile", "").json());
    }

    @Test
    @DisplayName("AC-20: DECLINED and 404 lookups fail the payment; PENDING, 503 and a slow answer leave it, one call per run")
    void lookupVariants() {
        String declined = stuckPayment(openInvoice());
        clock.set(AT_CUTOFF);
        STUB.script(CHARGE_LOOKUP, Reply.of(200, chargeBody("ch_8", "DECLINED", "card_declined")));
        assertEquals(report(1, 0, 1, 0), post("/api/payments/reconcile", "").json());
        assertEquals("DECLINED:card_declined", get("/api/payments/" + declined).text("failureReason"));
        assertEquals(1, outboxCount(declined, "PAYMENT_FAILED"));

        clock.set(T0);
        String absent = stuckPayment(openInvoice());
        clock.set(AT_CUTOFF);
        STUB.script(CHARGE_LOOKUP, Reply.of(404, ""));
        assertEquals(report(1, 0, 1, 0), post("/api/payments/reconcile", "").json());
        assertEquals("NOT_CHARGED", get("/api/payments/" + absent).text("failureReason"));
        assertEquals("FAILED", get("/api/payments/" + absent).text("status"));
        assertEquals(1, outboxCount(absent, "PAYMENT_FAILED"));

        clock.set(T0);
        String unknown = stuckPayment(openInvoice());
        clock.set(AT_CUTOFF);
        JsonNode before = get("/api/payments/" + unknown).json();
        for (Reply reply : List.of(Reply.of(200, chargeBody("ch_2", "PENDING", null)), Reply.of(503, ""),
                Reply.of(200, chargeBody("ch_7", "SUCCEEDED", null)).delayed(Duration.ofSeconds(1)))) {
            STUB.script(CHARGE_LOOKUP, reply);
            int calls = STUB.requests(CHARGE_LOOKUP).size();
            assertEquals(report(1, 0, 0, 1), post("/api/payments/reconcile", "").json());
            assertEquals(calls + 1, STUB.requests(CHARGE_LOOKUP).size());
        }
        assertEquals(before, get("/api/payments/" + unknown).json());
    }

    @Test
    @DisplayName("AC-20: SUCCEEDED and FAILED payments are not checked")
    void closedPaymentsAreSkipped() {
        pay(openInvoice(), "pay-1");
        STUB.script(CHARGE, Reply.of(422, ""));
        pay(openInvoice(), "pay-1");
        clock.set(AT_CUTOFF);

        assertEquals(report(0, 0, 0, 0), post("/api/payments/reconcile", "").json());
        assertEquals(0, STUB.requests(CHARGE_LOOKUP).size());
    }

    @Test
    @DisplayName("AC-21: a stuck refund and a stuck payment are both checked; refund lookups close or keep the refund")
    void reconcilesRefunds() {
        String paymentId = pay(openInvoice(), "pay-1").text("id");
        STUB.script(REFUND, Reply.of(503, ""));
        String refundId = refund(paymentId, "ref-1", "30.00").text("id");
        stuckPayment(openInvoice());
        clock.set(AT_CUTOFF);
        STUB.script(CHARGE_LOOKUP, Reply.of(200, chargeBody("ch_2", "PENDING", null)));

        STUB.script(REFUND_LOOKUP, Reply.of(503, ""));
        assertEquals(report(2, 0, 0, 2), post("/api/payments/reconcile", "").json());
        assertEquals("PENDING", refundStatus(paymentId));
        assertEquals("merchantReference=" + refundId, STUB.requests(REFUND_LOOKUP).get(0).query());

        STUB.script(REFUND_LOOKUP, Reply.of(200, refundBody("re_7", "SUCCEEDED")));
        assertEquals(report(2, 1, 0, 1), post("/api/payments/reconcile", "").json());
        JsonNode refund = get("/api/payments/" + paymentId + "/refunds").json().get(0);
        assertEquals("SUCCEEDED", refund.get("status").asString());
        assertEquals("re_7", refund.get("gatewayRefundId").asString());
        assertEquals("30.00", get("/api/payments/" + paymentId).text("refundedAmount"));
        assertEquals("PARTIALLY_REFUNDED", get("/api/payments/" + paymentId).text("status"));
        assertEquals(1, outboxCount(paymentId, "PAYMENT_REFUNDED"));
    }

    @Test
    @DisplayName("AC-21: FAILED and 404 refund lookups fail the refund and leave the payment unchanged")
    void failsRefunds() {
        String paymentId = pay(openInvoice(), "pay-1").text("id");
        STUB.script(REFUND, Reply.of(503, ""));
        refund(paymentId, "ref-1", "30.00");
        refund(paymentId, "ref-2", "40.00");
        clock.set(AT_CUTOFF);
        STUB.script(REFUND_LOOKUP, Reply.of(200, refundBody("re_8", "FAILED")), Reply.of(404, ""));

        assertEquals(report(2, 0, 2, 0), post("/api/payments/reconcile", "").json());

        JsonNode refunds = get("/api/payments/" + paymentId + "/refunds").json();
        assertEquals("FAILED", refunds.get(0).get("failureReason").asString());
        assertEquals("re_8", refunds.get(0).get("gatewayRefundId").asString());
        assertEquals("NOT_REFUNDED", refunds.get(1).get("failureReason").asString());
        assertEquals("0.00", get("/api/payments/" + paymentId).text("refundedAmount"));
        assertEquals("SUCCEEDED", get("/api/payments/" + paymentId).text("status"));
    }

    @Test
    @DisplayName("AC-22: with reconcile-interval PT1H there is no background lookup during the test")
    void noEarlyBackgroundRun() throws InterruptedException {
        stuckPayment(openInvoice());
        clock.set(T0.plus(Duration.ofHours(1)));

        Thread.sleep(1_000);

        assertEquals(0, STUB.requests(CHARGE_LOOKUP).size());
        assertTrue(STUB.requests().stream().noneMatch(request -> request.route().startsWith("GET")));
    }

    private String stuckPayment(InvoiceRef invoice) {
        STUB.script(CHARGE, Reply.of(503, ""));
        String id = pay(invoice, "pay-1").text("id");
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)));
        return id;
    }

    private String refundStatus(String paymentId) {
        return get("/api/payments/" + paymentId + "/refunds").json().get(0).get("status").asString();
    }

    private static JsonNode report(int checked, int succeeded, int failed, int stillPending) {
        return JSON.readTree("{\"checked\":" + checked + ",\"succeeded\":" + succeeded + ",\"failed\":" + failed
                + ",\"stillPending\":" + stillPending + "}");
    }
}
