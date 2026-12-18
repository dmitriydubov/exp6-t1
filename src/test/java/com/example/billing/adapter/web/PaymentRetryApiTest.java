package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.web.PaymentFlowApiTest.assertRefusal;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Recorded;
import com.example.billing.adapter.gateway.GatewayStub.Reply;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@PaymentApiTest
class PaymentRetryApiTest extends StubbedPaymentApiSupport {

    @Tag("risk-infra-errors")
    @Test
    @DisplayName("AC-6: 503, then 429, then 201 SUCCEEDED make three calls with one idempotency key and body")
    void retriesTransientFailures() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(503, ""), Reply.of(429, ""), Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)));

        ApiReply reply = pay(invoice, "pay-1");

        assertEquals(201, reply.status());
        assertEquals("SUCCEEDED", reply.text("status"));
        assertEquals("3", reply.text("attempts"));
        assertSameCalls(STUB.requests(CHARGE), 3, reply.text("id"));
    }

    @Tag("risk-infra-errors")
    @Test
    @DisplayName("AC-7: a gateway that always answers 503 gets three calls; the payment stays PENDING without a charge")
    void exhaustsRetries() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(503, ""));

        ApiReply reply = pay(invoice, "pay-1");

        assertEquals(202, reply.status());
        assertEquals("PENDING", reply.text("status"));
        assertNull(reply.text("chargeId"));
        assertNull(reply.text("failureReason"));
        assertEquals("3", reply.text("attempts"));
        assertEquals(3, STUB.requests(CHARGE).size());
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, jdbc.sql("SELECT COUNT(*) FROM outbox_events WHERE aggregate_id IN (:invoice, :payment)")
                .param("invoice", invoice.id()).param("payment", reply.text("id")).query(Integer.class).single());
    }

    @Test
    @DisplayName("AC-9: while the charge call hangs, reads, manual pay, another key and a replay answer without waiting")
    void noTransactionDuringGatewayCall() throws Exception {
        InvoiceRef invoice = openInvoice();
        STUB.holdNextCharge();
        CompletableFuture<ApiReply> first = CompletableFuture.supplyAsync(() -> pay(invoice, "pay-1"));
        assertTrue(STUB.awaitHeldCharge(Duration.ofSeconds(10)));

        ApiReply list = get("/api/invoices/" + invoice.id() + "/payments");
        JsonNode pending = list.json().get(0);
        String paymentId = pending.get("id").asString();
        ApiReply manual = post("/api/invoices/" + invoice.id() + "/pay", "");
        ApiReply otherKey = pay(invoice, "pay-2");
        ApiReply replay = pay(invoice, "pay-1");
        boolean answeredWhileHeld = !first.isDone();
        STUB.release();
        ApiReply completed = first.get(10, TimeUnit.SECONDS);

        assertTrue(answeredWhileHeld);
        assertEquals(1, list.json().size());
        assertEquals("PENDING", pending.get("status").asString());
        assertEquals(0, pending.get("attempts").asInt());
        assertTrue(pending.get("chargeId").isNull());
        assertRefusal(manual, 409, "PAYMENT_IN_PROGRESS", paymentId);
        assertRefusal(otherKey, 409, "PAYMENT_IN_PROGRESS", paymentId);
        assertEquals(200, replay.status());
        assertEquals("PENDING", replay.text("status"));
        assertTrue(replay.json().get("replayed").asBoolean());
        assertEquals(1, STUB.requests(CHARGE).size());
        assertEquals(201, completed.status());
        assertEquals("SUCCEEDED", completed.text("status"));
        assertFalse(completed.json().get("replayed").asBoolean());
    }

    static void assertSameCalls(List<Recorded> calls, int expected, String paymentId) {
        assertEquals(expected, calls.size());
        assertEquals(List.of(paymentId), calls.stream().map(Recorded::idempotencyKey).distinct().toList());
        assertEquals(1, calls.stream().map(Recorded::body).distinct().count());
    }
}
