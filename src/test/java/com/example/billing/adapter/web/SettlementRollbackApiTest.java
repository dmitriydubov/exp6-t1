package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND_LOOKUP;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.example.billing.adapter.gateway.GatewayStub.Reply;
import com.example.billing.application.AuditEventRepository;
import com.example.billing.application.WebhookSigner;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@Tag("no-mutate")
@Tag("risk-atomicity")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        PaymentApiProperties.DATABASE + "payments-rollback" + PaymentApiProperties.DATABASE_OPTIONS,
        PaymentApiProperties.FAST_BACKOFF,
        PaymentApiProperties.NO_BACKGROUND_RECONCILE
})
@Import(PaymentTestConfiguration.class)
class SettlementRollbackApiTest extends StubbedPaymentApiSupport {

    @MockitoSpyBean
    private AuditEventRepository auditEvents;

    @AfterEach
    void restoreAudit() {
        reset(auditEvents);
    }

    @Test
    @DisplayName("AC-36: a failure on the INVOICE_PAID audit after a gateway answer rolls back the whole outcome step")
    void gatewayOutcomeRollsBack() {
        InvoiceRef invoice = openInvoice();
        failAuditOf("INVOICE_PAID");

        ApiReply reply = pay(invoice, "pay-1");

        assertEquals(500, reply.status());
        String paymentId = onlyPayment(invoice);
        assertUnsettled(invoice, paymentId);
        assertEquals("0", get("/api/payments/" + paymentId).text("attempts"));
        assertNextReconciliationCloses(invoice, paymentId);
    }

    @Test
    @DisplayName("AC-36: a failure on the INVOICE_PAID audit of a webhook rolls back the step and the stored event")
    void webhookRollsBack() {
        InvoiceRef invoice = openInvoice();
        String paymentId = stuckPayment(invoice);
        String body = WebhookSigner.succeeded("evt_rollback", paymentId);
        failAuditOf("INVOICE_PAID");

        assertEquals(500, deliver(body).status());

        assertUnsettled(invoice, paymentId);
        assertEquals(0, jdbc.sql("SELECT COUNT(*) FROM payment_gateway_events WHERE event_id = 'evt_rollback'")
                .query(Integer.class).single());
        reset(auditEvents);
        assertEquals("APPLIED", deliver(body).text("outcome"));
    }

    @Test
    @DisplayName("AC-36: a failure on the INVOICE_PAID audit during reconciliation rolls back; the next run closes the payment")
    void reconciliationRollsBack() {
        InvoiceRef invoice = openInvoice();
        String paymentId = stuckPayment(invoice);
        STUB.script(CHARGE_LOOKUP, Reply.of(200, chargeBody("ch_7", "SUCCEEDED", null)));
        clock.set(T0.plus(Duration.ofMinutes(15)));
        failAuditOf("INVOICE_PAID");

        assertEquals(500, post("/api/payments/reconcile", "").status());

        assertUnsettled(invoice, paymentId);
        assertNextReconciliationCloses(invoice, paymentId);
    }

    @Test
    @DisplayName("AC-36: a failure on the PAYMENT_REFUNDED audit keeps the refund PENDING and the refunded amount")
    void refundRollsBack() {
        String paymentId = pay(openInvoice(), "pay-1").text("id");
        failAuditOf("PAYMENT_REFUNDED");

        assertEquals(500, refund(paymentId, "ref-1", "30.00").status());

        assertEquals("PENDING", get("/api/payments/" + paymentId + "/refunds").json().get(0).get("status").asString());
        assertEquals("0.00", get("/api/payments/" + paymentId).text("refundedAmount"));
        assertEquals(0, outboxCount(paymentId, "PAYMENT_REFUNDED"));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));

        reset(auditEvents);
        STUB.script(REFUND_LOOKUP, Reply.of(200, refundBody("re_7", "SUCCEEDED")));
        clock.set(T0.plus(Duration.ofMinutes(15)));
        post("/api/payments/reconcile", "");
        assertEquals("SUCCEEDED", get("/api/payments/" + paymentId + "/refunds").json().get(0).get("status")
                .asString());
        assertEquals("30.00", get("/api/payments/" + paymentId).text("refundedAmount"));
        STUB.script(REFUND, Reply.of(201, refundBody("re_1", "SUCCEEDED")));
    }

    private void failAuditOf(String eventType) {
        doThrow(new IllegalStateException("audit store unavailable"))
                .when(auditEvents).append(argThat(event -> event != null && eventType.equals(event.eventType())));
    }

    private void assertUnsettled(InvoiceRef invoice, String paymentId) {
        assertEquals("PENDING", get("/api/payments/" + paymentId).text("status"));
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, outboxCount(invoice.id(), "INVOICE_PAID"));
        assertEquals(List.of(), auditTypes("PAYMENT", paymentId));
        assertEquals(List.of("INVOICE_ISSUED"), auditTypes("INVOICE", invoice.id()));
    }

    private void assertNextReconciliationCloses(InvoiceRef invoice, String paymentId) {
        reset(auditEvents);
        STUB.script(CHARGE_LOOKUP, Reply.of(200, chargeBody("ch_7", "SUCCEEDED", null)));
        clock.set(T0.plus(Duration.ofMinutes(15)));
        post("/api/payments/reconcile", "");
        assertEquals("SUCCEEDED", get("/api/payments/" + paymentId).text("status"));
        assertEquals("PAID", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(1, outboxCount(invoice.id(), "INVOICE_PAID"));
    }

    private String stuckPayment(InvoiceRef invoice) {
        STUB.script(CHARGE, Reply.of(503, ""));
        return pay(invoice, "pay-1").text("id");
    }

    private String onlyPayment(InvoiceRef invoice) {
        return jdbc.sql("SELECT id FROM payments WHERE invoice_id = :id").param("id", invoice.id())
                .query(String.class).single();
    }
}
