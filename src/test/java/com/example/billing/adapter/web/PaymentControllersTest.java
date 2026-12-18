package com.example.billing.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.BillingException;
import com.example.billing.application.GatewayResponse;
import com.example.billing.application.PaymentTestFixture;
import com.example.billing.application.WebhookSigner;
import com.example.billing.domain.Invoice;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class PaymentControllersTest {

    private final PaymentTestFixture fx = new PaymentTestFixture();
    private final PaymentController payments = new PaymentController(fx.paymentService, fx.paymentQueries);
    private final RefundController refunds = new RefundController(fx.refundService, fx.paymentQueries);
    private final ReconciliationController reconciliation = new ReconciliationController(fx.reconciliation);
    private final GatewayWebhookController webhooks = new GatewayWebhookController(fx.webhookService);

    @Test
    @DisplayName("AC-1: a new payment answers 201 with the payment view; a replay answers 200 with replayed true")
    void paymentCodesAndView() {
        Invoice invoice = fx.openInvoice();

        ResponseEntity<PaymentView> created = payments.pay(invoice.id(), new PaymentRequest("pay-1"));
        ResponseEntity<PaymentView> replay = payments.pay(invoice.id(), new PaymentRequest("pay-1"));

        PaymentView view = created.getBody();
        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals(new PaymentView(view.id(), invoice.id(), invoice.accountId(), "120.50", "0.00", "SUCCEEDED",
                "ch_1", null, 1, "2027-03-10T12:00:00Z", "2027-03-10T12:00:00Z", false), view);
        assertEquals(HttpStatus.OK, replay.getStatusCode());
        assertTrue(replay.getBody().replayed());
        assertEquals(view.id(), replay.getBody().id());
        assertEquals(List.of(view), payments.listByInvoice(invoice.id()));
        assertEquals(view, payments.get(view.id()));
    }

    @Test
    @DisplayName("AC-3: a payment left PENDING answers 202")
    void pendingPaymentIsAccepted() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(PaymentTestFixture.pendingCharge("ch_2"));

        ResponseEntity<PaymentView> accepted = payments.pay(invoice.id(), new PaymentRequest("pay-1"));

        assertEquals(HttpStatus.ACCEPTED, accepted.getStatusCode());
        assertEquals("PENDING", accepted.getBody().status());
        assertEquals("ch_2", accepted.getBody().chargeId());
        assertFalse(accepted.getBody().replayed());
    }

    @Test
    @DisplayName("AC-23: a new refund answers 201, a PENDING one 202, a replay 200; refunds are listed in order")
    void refundCodesAndViews() {
        String paymentId = payments.pay(fx.openInvoice().id(), new PaymentRequest("pay-1")).getBody().id();

        ResponseEntity<RefundView> created = refunds.refund(paymentId, new RefundRequest("ref-1", "30.00"));
        ResponseEntity<RefundView> replay = refunds.refund(paymentId, new RefundRequest("ref-1", "30"));
        fx.gateway.scriptRefunds(GatewayResponse.unavailable());
        ResponseEntity<RefundView> pending = refunds.refund(paymentId, new RefundRequest("ref-2", "10.00"));

        RefundView view = created.getBody();
        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals(new RefundView(view.id(), paymentId, "30.00", "SUCCEEDED", "re_1", null,
                "2027-03-10T12:00:00Z", "2027-03-10T12:00:00Z", false), view);
        assertEquals(HttpStatus.OK, replay.getStatusCode());
        assertTrue(replay.getBody().replayed());
        assertEquals(HttpStatus.ACCEPTED, pending.getStatusCode());
        assertNull(pending.getBody().gatewayRefundId());
        assertEquals(List.of(view, pending.getBody()), refunds.list(paymentId));
        assertEquals("30.00", payments.get(paymentId).refundedAmount());
        assertEquals("PARTIALLY_REFUNDED", payments.get(paymentId).status());
    }

    @Test
    @DisplayName("AC-20: the reconcile endpoint returns the counters of the run")
    void reconcileView() {
        assertEquals(new ReconcileView(0, 0, 0, 0), reconciliation.reconcile());
    }

    @Test
    @DisplayName("AC-17: the webhook answers the event id and the outcome; a missing body is an empty body")
    void webhookView() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.unavailable());
        String paymentId = payments.pay(invoice.id(), new PaymentRequest("pay-1")).getBody().id();
        String body = WebhookSigner.succeeded("evt_1", paymentId);

        WebhookAckView ack = webhooks.receive(WebhookSigner.header(body), body.getBytes(StandardCharsets.UTF_8));
        BillingException noBody = assertThrows(BillingException.class,
                () -> webhooks.receive(WebhookSigner.header(""), null));

        assertEquals(new WebhookAckView("evt_1", "APPLIED"), ack);
        assertEquals("body", noBody.detail());
    }
}
