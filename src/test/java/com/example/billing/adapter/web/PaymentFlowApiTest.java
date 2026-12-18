package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Recorded;
import com.example.billing.adapter.gateway.GatewayStub.Reply;
import com.example.billing.adapter.web.GatewayTransactionProbe.Observation;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@PaymentApiTest
class PaymentFlowApiTest extends StubbedPaymentApiSupport {

    @Test
    @DisplayName("AC-1: a payment with the default stub is 201 SUCCEEDED, pays the invoice, writes INVOICE_PAID and the audit")
    void paysInvoice() {
        InvoiceRef invoice = openInvoice();

        ApiReply reply = pay(invoice, "pay-1");

        String id = reply.text("id");
        assertEquals(201, reply.status());
        assertEquals(Map.of("id", id, "invoiceId", invoice.id(), "accountId", invoice.accountId(), "amount", "120.50",
                "refundedAmount", "0.00", "status", "SUCCEEDED", "chargeId", "ch_1", "attempts", "1",
                "createdAt", "2027-03-10T12:00:00Z", "updatedAt", "2027-03-10T12:00:00Z"), fields(reply.json()));
        assertTrue(reply.json().get("failureReason").isNull());
        assertFalse(reply.json().get("replayed").asBoolean());
        List<Recorded> charges = STUB.requests(CHARGE);
        assertEquals(1, charges.size());
        assertEquals("application/json", charges.get(0).contentType());
        assertEquals(id, charges.get(0).idempotencyKey());
        assertEquals(JSON.readTree("{\"merchantReference\":\"" + id + "\",\"amount\":\"120.50\",\"currency\":\"USD\","
                + "\"description\":\"Invoice " + invoice.id() + "\"}"), JSON.readTree(charges.get(0).body()));
        ApiReply paidInvoice = get("/api/invoices/" + invoice.id());
        assertEquals("PAID", paidInvoice.text("status"));
        assertEquals("2027-03-10T12:00:00Z", paidInvoice.text("paidAt"));
        assertEquals(1, outboxCount(invoice.id(), "INVOICE_PAID"));
        assertEquals(JSON.readTree("{\"invoiceId\":\"" + invoice.id() + "\",\"accountId\":\"" + invoice.accountId()
                + "\",\"subscriptionId\":\"" + invoice.subscriptionId() + "\",\"paymentId\":\"" + id
                + "\",\"amount\":\"120.50\",\"paidAt\":\"2027-03-10T12:00:00Z\"}"),
                outboxPayload(invoice.id(), "INVOICE_PAID"));
        assertEquals("INVOICE", jdbc.sql("SELECT aggregate_type FROM outbox_events WHERE aggregate_id = :id")
                .param("id", invoice.id()).query(String.class).single());
        assertEquals(T0, jdbc.sql("SELECT created_at FROM outbox_events WHERE aggregate_id = :id")
                .param("id", invoice.id()).query(OffsetDateTime.class).single().toInstant());
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", id));
        assertEquals(List.of("INVOICE_ISSUED", "INVOICE_PAID"), auditTypes("INVOICE", invoice.id()));
    }

    @Test
    @DisplayName("AC-3: a PENDING charge answers 202 with its chargeId and writes no outbox or audit rows")
    void pendingCharge() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_2", "PENDING", null)));

        ApiReply reply = pay(invoice, "pay-1");

        assertEquals(202, reply.status());
        assertEquals("PENDING", reply.text("status"));
        assertEquals("ch_2", reply.text("chargeId"));
        assertEquals("1", reply.text("attempts"));
        assertNull(reply.text("failureReason"));
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, outboxCount(invoice.id(), "INVOICE_PAID"));
        assertEquals(0, outboxCount(reply.text("id"), "PAYMENT_FAILED"));
        assertEquals(List.of(), auditTypes("PAYMENT", reply.text("id")));
        assertEquals(List.of("INVOICE_ISSUED"), auditTypes("INVOICE", invoice.id()));
    }

    @Test
    @DisplayName("AC-4: a DECLINED charge is 201 FAILED with PAYMENT_FAILED; a second key then pays the invoice")
    void declinedThenPaid() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_3", "DECLINED", "insufficient_funds")));

        ApiReply declined = pay(invoice, "pay-1");

        String id = declined.text("id");
        assertEquals(201, declined.status());
        assertEquals("FAILED", declined.text("status"));
        assertEquals("DECLINED:insufficient_funds", declined.text("failureReason"));
        assertEquals("ch_3", declined.text("chargeId"));
        assertEquals("1", declined.text("attempts"));
        ApiReply openInvoice = get("/api/invoices/" + invoice.id());
        assertEquals("OPEN", openInvoice.text("status"));
        assertNull(openInvoice.text("paidAt"));
        assertEquals(JSON.readTree("{\"paymentId\":\"" + id + "\",\"invoiceId\":\"" + invoice.id()
                + "\",\"reason\":\"DECLINED:insufficient_funds\"}"), outboxPayload(id, "PAYMENT_FAILED"));
        assertEquals("PAYMENT", jdbc.sql("SELECT aggregate_type FROM outbox_events WHERE aggregate_id = :id")
                .param("id", id).query(String.class).single());

        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)));
        ApiReply paid = pay(invoice, "pay-2");
        assertEquals(201, paid.status());
        assertEquals("SUCCEEDED", paid.text("status"));
    }

    @Test
    @DisplayName("AC-4: a DECLINED charge without a decline code has the reason DECLINED:")
    void declinedWithoutCode() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_3", "DECLINED", null)));

        assertEquals("DECLINED:", pay(invoice, "pay-1").text("failureReason"));
    }

    @Test
    @DisplayName("AC-5: a 422 from the gateway is one call and a 201 FAILED payment with GATEWAY_REJECTED:422")
    void rejectedCharge() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(422, "{\"error\":\"invalid\"}"));

        ApiReply reply = pay(invoice, "pay-1");

        assertEquals(1, STUB.requests(CHARGE).size());
        assertEquals(201, reply.status());
        assertEquals("FAILED", reply.text("status"));
        assertEquals("GATEWAY_REJECTED:422", reply.text("failureReason"));
        assertEquals("1", reply.text("attempts"));
        assertEquals("GATEWAY_REJECTED:422", outboxPayload(reply.text("id"), "PAYMENT_FAILED").get("reason").asString());
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
    }

    @Tag("risk-replay")
    @Test
    @DisplayName("AC-10: a replay of pay-1, also with spaces, is 200 with the current state and no new calls or rows")
    void replays() {
        InvoiceRef paidInvoice = openInvoice();
        String paidId = pay(paidInvoice, "pay-1").text("id");
        InvoiceRef declinedInvoice = openInvoice();
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_3", "DECLINED", "insufficient_funds")));
        String failedId = pay(declinedInvoice, "pay-1").text("id");
        int calls = STUB.requests(CHARGE).size();

        ApiReply paidReplay = pay(paidInvoice, " pay-1 ");
        ApiReply failedReplay = pay(declinedInvoice, "pay-1");

        assertEquals(200, paidReplay.status());
        assertEquals(paidId, paidReplay.text("id"));
        assertEquals("SUCCEEDED", paidReplay.text("status"));
        assertTrue(paidReplay.json().get("replayed").asBoolean());
        assertEquals(200, failedReplay.status());
        assertEquals(failedId, failedReplay.text("id"));
        assertEquals("FAILED", failedReplay.text("status"));
        assertEquals(calls, STUB.requests(CHARGE).size());
        assertEquals(1, outboxCount(paidInvoice.id(), "INVOICE_PAID"));
        assertEquals(1, outboxCount(failedId, "PAYMENT_FAILED"));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paidId));
    }

    @Tag("risk-storage")
    @Tag("risk-state")
    @Test
    @DisplayName("AC-11: every refusal step of a payment answers once with its code and calls nothing")
    void refusalSteps() {
        InvoiceRef invoice = openInvoice();
        assertRefusal(post("/api/invoices/bad%20id/payments", "{}"), 400, "VALIDATION", "invoiceId");
        assertRefusal(pay(invoice, "k".repeat(65)), 400, "VALIDATION", "idempotencyKey");
        assertEquals(201, pay(openInvoice(), "k".repeat(64)).status());
        assertRefusal(post("/api/invoices/" + invoice.id() + "/payments", "{broken"), 400, "VALIDATION", "body");
        assertRefusal(pay(new InvoiceRef("unknown-invoice", null, null), "bad key"), 400, "VALIDATION",
                "idempotencyKey");
        assertRefusal(pay(new InvoiceRef("unknown-invoice", null, null), "pay-1"), 404, "NOT_FOUND",
                "unknown-invoice");
        InvoiceRef voided = openInvoice();
        post("/api/invoices/" + voided.id() + "/void", "");
        assertRefusal(pay(voided, "pay-1"), 422, "INVOICE_NOT_OPEN", "VOID");
        int callsBefore = STUB.requests(CHARGE).size();
        STUB.script(CHARGE, Reply.of(503, ""));
        String pendingId = pay(invoice, "pay-1").text("id");
        assertRefusal(pay(invoice, "pay-2"), 409, "PAYMENT_IN_PROGRESS", pendingId);
        assertEquals(callsBefore + 3, STUB.requests(CHARGE).size());
        assertEquals(1, jdbc.sql("SELECT COUNT(*) FROM payments WHERE invoice_id = :id").param("id", invoice.id())
                .query(Integer.class).single());
    }

    @Tag("risk-order")
    @Test
    @DisplayName("AC-12: payments are read by id and listed per invoice in creation order at equal timestamps")
    void readsPayments() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_3", "DECLINED", "card_declined")),
                Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)));
        ApiReply failed = pay(invoice, "pay-1");
        ApiReply paid = pay(invoice, "pay-2");

        ApiReply single = get("/api/payments/" + paid.text("id"));
        ApiReply list = get("/api/invoices/" + invoice.id() + "/payments");

        assertEquals(200, single.status());
        assertEquals(fields(paid.json()), fields(single.json()));
        assertFalse(single.json().get("replayed").asBoolean());
        assertEquals(List.of(failed.text("id"), paid.text("id")),
                list.json().valueStream().map(node -> node.get("id").asString()).toList());
        list.json().valueStream().forEach(node -> assertFalse(node.get("replayed").asBoolean()));
        assertEquals(0, get("/api/invoices/" + openInvoice().id() + "/payments").json().size());
        assertRefusal(get("/api/payments/unknown-payment"), 404, "NOT_FOUND", "unknown-payment");
        assertRefusal(get("/api/invoices/unknown-invoice/payments"), 404, "NOT_FOUND", "unknown-invoice");
        assertRefusal(get("/api/payments/bad%20id"), 400, "VALIDATION", "paymentId");
        assertRefusal(get("/api/invoices/bad%20id/payments"), 400, "VALIDATION", "invoiceId");
    }

    @Tag("risk-contract")
    @Tag("risk-state")
    @Test
    @DisplayName("AC-13: manual pay and void are 409 PAYMENT_IN_PROGRESS while a payment is PENDING, unchanged otherwise")
    void manualOperations() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(503, ""));
        String pendingId = pay(invoice, "pay-1").text("id");

        assertRefusal(post("/api/invoices/" + invoice.id() + "/pay", ""), 409, "PAYMENT_IN_PROGRESS", pendingId);
        assertRefusal(post("/api/invoices/" + invoice.id() + "/void", ""), 409, "PAYMENT_IN_PROGRESS", pendingId);
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));

        InvoiceRef failedOnly = openInvoice();
        STUB.script(CHARGE, Reply.of(422, ""));
        pay(failedOnly, "pay-1");
        clock.set(T0.plusSeconds(60));
        ApiReply manual = post("/api/invoices/" + failedOnly.id() + "/pay", "");
        assertEquals(200, manual.status());
        assertEquals("PAID", manual.text("status"));
        assertEquals("2027-03-10T12:01:00Z", manual.text("paidAt"));
        assertRefusal(post("/api/invoices/" + failedOnly.id() + "/pay", ""), 422, "INVOICE_NOT_OPEN", "PAID");
        assertEquals(0, outboxCount(failedOnly.id(), "INVOICE_PAID"));
        ApiReply voided = post("/api/invoices/" + openInvoice().id() + "/void", "");
        assertEquals(200, voided.status());
        assertEquals("VOID", voided.text("status"));
    }

    @Test
    @DisplayName("AC-35: no gateway call of a payment, a refund or a reconciliation runs inside a database transaction")
    void gatewayCallsRunOutsideTransactions() {
        InvoiceRef invoice = openInvoice();
        String paymentId = pay(invoice, "pay-1").text("id");
        refund(paymentId, "ref-1", "30.00");
        STUB.script(CHARGE, Reply.of(503, ""));
        pay(openInvoice(), "pay-1");
        STUB.script("POST /v1/refunds", Reply.of(503, ""));
        refund(paymentId, "ref-2", "10.00");
        clock.set(T0.plusSeconds(3600));
        post("/api/payments/reconcile", "");

        List<Observation> observations = transactionProbe.observations();
        assertEquals(List.of("charge", "refund", "charge", "charge", "charge", "refund", "refund", "refund"),
                observations.subList(0, 8).stream().map(Observation::operation).toList());
        assertEquals(List.of("findCharge", "findRefund"),
                observations.subList(8, observations.size()).stream().map(Observation::operation).distinct().toList());
        assertTrue(observations.stream().noneMatch(Observation::transactionActive));
    }

    private static Map<String, String> fields(JsonNode json) {
        Map<String, String> fields = new TreeMap<>();
        json.properties().forEach(entry -> {
            if (!entry.getValue().isNull() && !"replayed".equals(entry.getKey())) {
                fields.put(entry.getKey(), entry.getValue().asString());
            }
        });
        return fields;
    }

    static void assertRefusal(ApiReply reply, int status, String error, String detail) {
        assertEquals(status, reply.status(), reply.json().toString());
        assertEquals(error, reply.text("error"));
        assertEquals(detail, reply.text("detail"));
    }
}
