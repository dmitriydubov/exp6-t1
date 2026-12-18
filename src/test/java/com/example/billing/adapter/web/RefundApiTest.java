package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static com.example.billing.adapter.web.PaymentFlowApiTest.assertRefusal;
import static com.example.billing.adapter.web.PaymentRetryApiTest.assertSameCalls;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Recorded;
import com.example.billing.adapter.gateway.GatewayStub.Reply;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@PaymentApiTest
class RefundApiTest extends StubbedPaymentApiSupport {

    @Tag("risk-money")
    @Test
    @DisplayName("AC-23: refunds of 30.00 and 90.50 move the payment to PARTIALLY_REFUNDED and REFUNDED; 0.01 more is refused")
    void refundsInParts() {
        InvoiceRef invoice = openInvoice();
        String paymentId = pay(invoice, "pay-1").text("id");

        ApiReply first = refund(paymentId, "ref-1", "30.00");

        String refundId = first.text("id");
        assertEquals(201, first.status());
        assertEquals(paymentId, first.text("paymentId"));
        assertEquals("30.00", first.text("amount"));
        assertEquals("SUCCEEDED", first.text("status"));
        assertEquals("re_1", first.text("gatewayRefundId"));
        assertNull(first.text("failureReason"));
        assertEquals("2027-03-10T12:00:00Z", first.text("createdAt"));
        assertEquals("2027-03-10T12:00:00Z", first.text("updatedAt"));
        assertFalse(first.json().get("replayed").asBoolean());
        Recorded call = STUB.requests(REFUND).get(0);
        assertEquals(1, STUB.requests(REFUND).size());
        assertEquals(refundId, call.idempotencyKey());
        assertEquals(JSON.readTree("{\"chargeId\":\"ch_1\",\"merchantReference\":\"" + refundId
                + "\",\"amount\":\"30.00\"}"), JSON.readTree(call.body()));
        ApiReply partially = get("/api/payments/" + paymentId);
        assertEquals("30.00", partially.text("refundedAmount"));
        assertEquals("PARTIALLY_REFUNDED", partially.text("status"));
        assertEquals(JSON.readTree("{\"paymentId\":\"" + paymentId + "\",\"refundId\":\"" + refundId
                + "\",\"amount\":\"30.00\",\"refundedTotal\":\"30.00\"}"), outboxPayload(paymentId, "PAYMENT_REFUNDED"));
        assertEquals(List.of("PAYMENT_SUCCEEDED", "PAYMENT_REFUNDED"), auditTypes("PAYMENT", paymentId));
        assertEquals("PAID", get("/api/invoices/" + invoice.id()).text("status"));

        assertEquals(201, refund(paymentId, "ref-2", "90.50").status());
        ApiReply refunded = get("/api/payments/" + paymentId);
        assertEquals("120.50", refunded.text("refundedAmount"));
        assertEquals("REFUNDED", refunded.text("status"));
        assertEquals(List.of("30.00", "120.50"), jdbc.sql("SELECT payload FROM outbox_events WHERE aggregate_id = :id "
                + "AND event_type = 'PAYMENT_REFUNDED' ORDER BY seq").param("id", paymentId).query(String.class).list()
                .stream().map(payload -> JSON.readTree(payload).get("refundedTotal").asString()).toList());
        assertRefusal(refund(paymentId, "ref-3", "0.01"), 422, "PAYMENT_NOT_REFUNDABLE", "REFUNDED");
        assertRefusal(pay(invoice, "pay-2"), 422, "INVOICE_NOT_OPEN", "PAID");
    }

    @Tag("risk-infra-errors")
    @Test
    @DisplayName("AC-24: FAILED, 422, 503 then success, and always 503 give FAILED, FAILED, SUCCEEDED and PENDING refunds")
    void gatewayOutcomes() {
        String paymentId = pay(openInvoice(), "pay-1").text("id");
        STUB.script(REFUND, Reply.of(201, refundBody("re_2", "FAILED")));
        ApiReply failed = refund(paymentId, "ref-1", "30.00");
        STUB.script(REFUND, Reply.of(422, ""));
        ApiReply rejected = refund(paymentId, "ref-2", "30.00");
        STUB.script(REFUND, Reply.of(503, ""), Reply.of(201, refundBody("re_3", "SUCCEEDED")));
        int callsBefore = STUB.requests(REFUND).size();
        ApiReply retried = refund(paymentId, "ref-3", "30.00");
        List<Recorded> retriedCalls = STUB.requests(REFUND).subList(callsBefore, STUB.requests(REFUND).size());
        STUB.script(REFUND, Reply.of(503, ""));
        ApiReply pending = refund(paymentId, "ref-4", "30.00");

        assertEquals(201, failed.status());
        assertEquals("FAILED", failed.text("status"));
        assertEquals("FAILED", failed.text("failureReason"));
        assertEquals("re_2", failed.text("gatewayRefundId"));
        assertEquals(201, rejected.status());
        assertEquals("GATEWAY_REJECTED:422", rejected.text("failureReason"));
        assertEquals(201, retried.status());
        assertEquals("SUCCEEDED", retried.text("status"));
        assertSameCalls(retriedCalls, 2, retried.text("id"));
        assertEquals(202, pending.status());
        assertEquals("PENDING", pending.text("status"));
        assertEquals(callsBefore + 2 + 3, STUB.requests(REFUND).size());
        ApiReply payment = get("/api/payments/" + paymentId);
        assertEquals("30.00", payment.text("refundedAmount"));
        assertEquals(1, outboxCount(paymentId, "PAYMENT_REFUNDED"));
    }

    @Tag("risk-replay")
    @Test
    @DisplayName("AC-25: a replay with 30.00 or 30 is 200 without a gateway call, 31.00 is 409; after REFUNDED it is still 200")
    void replays() {
        String paymentId = pay(openInvoice(), "pay-1").text("id");
        String refundId = refund(paymentId, "ref-1", "30.00").text("id");

        ApiReply same = refund(paymentId, "ref-1", "30.00");
        ApiReply shortForm = refund(paymentId, "ref-1", "30");
        ApiReply conflict = refund(paymentId, "ref-1", "31.00");
        refund(paymentId, "ref-2", "90.50");
        ApiReply afterRefunded = refund(paymentId, "ref-1", "30.00");

        for (ApiReply replay : List.of(same, shortForm, afterRefunded)) {
            assertEquals(200, replay.status());
            assertEquals(refundId, replay.text("id"));
            assertTrue(replay.json().get("replayed").asBoolean());
        }
        assertRefusal(conflict, 409, "IDEMPOTENCY_CONFLICT", "ref-1");
        assertEquals(2, STUB.requests(REFUND).size());
    }

    @Tag("risk-storage")
    @Tag("risk-input-cost")
    @Tag("risk-money")
    @Tag("risk-state")
    @Test
    @DisplayName("AC-26: every refusal step of a refund answers once with its code and calls nothing")
    void refusalSteps() {
        String paymentId = pay(openInvoice(), "pay-1").text("id");
        assertRefusal(post("/api/payments/bad%20id/refunds", "{}"), 400, "VALIDATION", "paymentId");
        assertRefusal(refund(paymentId, "bad key", "1.00"), 400, "VALIDATION", "idempotencyKey");
        for (String amount : List.of("0.00", "-1.00", "30.001", "abc", "1000000000000.00")) {
            assertRefusal(refund(paymentId, "ref-x", amount), 400, "VALIDATION", "amount");
        }
        assertRefusal(post("/api/payments/" + paymentId + "/refunds", "{\"idempotencyKey\":\"ref-x\"}"), 400,
                "VALIDATION", "amount");
        assertTimeoutPreemptively(Duration.ofSeconds(1),
                () -> assertRefusal(refund(paymentId, "ref-x", "1E+20000000"), 400, "VALIDATION", "amount"));
        assertRefusal(refund("unknown-payment", "ref-x", "1.00"), 404, "NOT_FOUND", "unknown-payment");
        STUB.script(CHARGE, Reply.of(503, ""));
        String pendingId = pay(openInvoice(), "pay-1").text("id");
        assertRefusal(refund(pendingId, "ref-x", "1.00"), 422, "PAYMENT_NOT_REFUNDABLE", "PENDING");
        assertEquals(0, STUB.requests(REFUND).size());

        assertEquals(201, refund(paymentId, "ref-1", "30.00").status());
        STUB.script(REFUND, Reply.of(503, ""));
        assertEquals(202, refund(paymentId, "ref-2", "50.00").status());
        int calls = STUB.requests(REFUND).size();
        assertRefusal(refund(paymentId, "ref-3", "40.51"), 422, "REFUND_EXCEEDS_PAYMENT", "40.50");
        assertEquals(calls, STUB.requests(REFUND).size());
        STUB.script(REFUND, Reply.of(201, refundBody("re_4", "SUCCEEDED")));
        assertEquals(201, refund(paymentId, "ref-4", "40.50").status());
        STUB.script(CHARGE, Reply.of(201, "{\"chargeId\":\"ch_1\",\"status\":\"SUCCEEDED\"}"));
        assertEquals(201, refund(pay(openInvoice(), "pay-1").text("id"), "ref-min", "0.01").status());
        assertEquals(0, jdbc.sql("SELECT COUNT(*) FROM refunds WHERE idempotency_key = 'ref-x' "
                        + "AND payment_id IN (:payment, :pending)")
                .param("payment", paymentId).param("pending", pendingId).query(Integer.class).single());
    }

    @Tag("risk-order")
    @Test
    @DisplayName("AC-27: refunds are listed in creation order at equal timestamps; none is [], unknown payment is 404")
    void listsRefunds() {
        String paymentId = pay(openInvoice(), "pay-1").text("id");
        String first = refund(paymentId, "ref-1", "30.00").text("id");
        String second = refund(paymentId, "ref-2", "20.00").text("id");

        ApiReply list = get("/api/payments/" + paymentId + "/refunds");

        assertEquals(200, list.status());
        assertEquals(List.of(first, second), list.json().valueStream().map(node -> node.get("id").asString()).toList());
        list.json().valueStream().forEach(node -> {
            assertFalse(node.get("replayed").asBoolean());
            assertEquals("SUCCEEDED", node.get("status").asString());
            assertEquals(paymentId, node.get("paymentId").asString());
        });
        assertEquals(0, get("/api/payments/" + pay(openInvoice(), "pay-1").text("id") + "/refunds").json().size());
        assertRefusal(get("/api/payments/unknown-payment/refunds"), 404, "NOT_FOUND", "unknown-payment");
    }
}
