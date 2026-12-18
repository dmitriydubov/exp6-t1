package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ReconciliationServiceTest {

    private static final Instant BEFORE_CUTOFF = Instant.parse("2027-03-10T12:14:59Z");
    private static final Instant AT_CUTOFF = Instant.parse("2027-03-10T12:15:00Z");

    private final PaymentTestFixture fx = new PaymentTestFixture();

    @Tag("risk-time")
    @Test
    @DisplayName("AC-20: a payment younger than stuck-after is not checked; at the threshold a SUCCEEDED lookup pays it")
    void reconcilesStuckPaymentAtThreshold() {
        Invoice invoice = fx.openInvoice();
        Payment pending = stuckPayment(invoice);
        fx.gateway.scriptChargeLookups(PaymentTestFixture.succeeded("ch_7"));
        fx.setNow(BEFORE_CUTOFF);

        assertEquals(new ReconcileReport(0, 0, 0, 0), fx.reconciliation.reconcile());
        assertTrue(fx.gateway.chargeLookupIds.isEmpty());

        fx.setNow(AT_CUTOFF);
        assertEquals(new ReconcileReport(1, 1, 0, 0), fx.reconciliation.reconcile());

        Payment paid = fx.payments.findById(pending.id()).orElseThrow();
        assertEquals(List.of(pending.id()), fx.gateway.chargeLookupIds);
        assertEquals(PaymentStatus.SUCCEEDED, paid.status());
        assertEquals("ch_7", paid.chargeId());
        assertEquals(3, paid.attempts());
        assertEquals(AT_CUTOFF, paid.updatedAt());
        assertEquals(InvoiceStatus.PAID, fx.invoice(invoice.id()).status());
        assertEquals(AT_CUTOFF, fx.invoice(invoice.id()).paidAt());
        assertEquals("INVOICE_PAID", fx.outbox.events().get(0).eventType());
        assertEquals(AT_CUTOFF.toString(), fx.outbox.events().get(0).payload().get("paidAt"));
        assertEquals("PAYMENT_SUCCEEDED",
                fx.billing.auditService.listByEntity("PAYMENT", pending.id()).get(0).eventType());

        assertEquals(new ReconcileReport(0, 0, 0, 0), fx.reconciliation.reconcile());
    }

    @Test
    @DisplayName("AC-20: a DECLINED lookup fails the payment with the decline code")
    void declinedLookupFailsPayment() {
        Payment pending = stuckPayment(fx.openInvoice());
        fx.gateway.scriptChargeLookups(PaymentTestFixture.declined("ch_8", "card_declined"));
        fx.setNow(AT_CUTOFF);

        assertEquals(new ReconcileReport(1, 0, 1, 0), fx.reconciliation.reconcile());

        Payment failed = fx.payments.findById(pending.id()).orElseThrow();
        assertEquals("DECLINED:card_declined", failed.failureReason());
        assertEquals("ch_8", failed.chargeId());
        assertEquals("PAYMENT_FAILED", fx.outbox.events().get(0).eventType());
    }

    @Test
    @DisplayName("AC-20: a 404 lookup fails the payment as NOT_CHARGED")
    void absentChargeFailsPayment() {
        Invoice invoice = fx.openInvoice();
        Payment pending = stuckPayment(invoice);
        fx.gateway.scriptChargeLookups(GatewayResponse.absent());
        fx.setNow(AT_CUTOFF);

        assertEquals(new ReconcileReport(1, 0, 1, 0), fx.reconciliation.reconcile());

        Payment failed = fx.payments.findById(pending.id()).orElseThrow();
        assertEquals(PaymentStatus.FAILED, failed.status());
        assertEquals("NOT_CHARGED", failed.failureReason());
        assertEquals("NOT_CHARGED", fx.outbox.events().get(0).payload().get("reason"));
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
    }

    @Test
    @DisplayName("AC-20: a PENDING lookup or a transient failure leaves the payment unchanged after one call")
    void pendingOrTransientLookupKeepsPayment() {
        Payment pending = stuckPayment(fx.openInvoice());
        fx.setNow(AT_CUTOFF);

        fx.gateway.scriptChargeLookups(PaymentTestFixture.pendingCharge("ch_2"));
        assertEquals(new ReconcileReport(1, 0, 0, 1), fx.reconciliation.reconcile());
        fx.gateway.scriptChargeLookups(GatewayResponse.unavailable());
        assertEquals(new ReconcileReport(1, 0, 0, 1), fx.reconciliation.reconcile());

        assertEquals(2, fx.gateway.chargeLookupIds.size());
        assertEquals(pending, fx.payments.findById(pending.id()).orElseThrow());
        assertTrue(fx.outbox.events().isEmpty());
    }

    @Tag("risk-race")
    @Test
    @DisplayName("AC-20: a payment closed by a webhook between selection and settlement counts only as checked")
    void closedElsewhereCountsAsChecked() {
        Payment pending = stuckPayment(fx.openInvoice());
        fx.gateway.scriptChargeLookups(PaymentTestFixture.succeeded("ch_7"));
        fx.gateway.onCall(operation -> fx.payments.put(new Payment(pending.id(), pending.invoiceId(),
                pending.accountId(), pending.idempotencyKey(), pending.amount(), pending.refundedAmount(),
                PaymentStatus.FAILED, "ch_x", "DECLINED:", pending.attempts(), pending.createdAt(), T0)));
        fx.setNow(AT_CUTOFF);

        assertEquals(new ReconcileReport(1, 0, 0, 0), fx.reconciliation.reconcile());
        assertTrue(fx.outbox.events().isEmpty());
    }

    @Test
    @DisplayName("AC-21: a stuck refund and a stuck payment are both checked; a SUCCEEDED refund lookup refunds the payment")
    void reconcilesStuckRefund() {
        Refund pending = stuckRefund();
        stuckPayment(fx.openInvoice());
        fx.gateway.scriptChargeLookups(PaymentTestFixture.pendingCharge("ch_2"));
        fx.gateway.scriptRefundLookups(PaymentTestFixture.refundSucceeded("re_7"));
        fx.setNow(AT_CUTOFF);

        assertEquals(new ReconcileReport(2, 1, 0, 1), fx.reconciliation.reconcile());

        Refund refunded = fx.refunds.findById(pending.id()).orElseThrow();
        assertEquals(RefundStatus.SUCCEEDED, refunded.status());
        assertEquals("re_7", refunded.gatewayRefundId());
        Payment payment = fx.payments.findById(pending.paymentId()).orElseThrow();
        assertEquals("30.00", payment.refundedAmount().toString());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, payment.status());
        assertEquals("PAYMENT_REFUNDED", fx.outbox.events().get(fx.outbox.events().size() - 1).eventType());
        assertEquals(List.of(pending.id()), fx.gateway.refundLookupIds);
    }

    @Test
    @DisplayName("AC-21: FAILED and 404 refund lookups fail the refund; a transient failure leaves it PENDING")
    void refundLookupOutcomes() {
        Refund pending = stuckRefund();
        fx.setNow(AT_CUTOFF);

        fx.gateway.scriptRefundLookups(GatewayResponse.unavailable());
        assertEquals(new ReconcileReport(1, 0, 0, 1), fx.reconciliation.reconcile());
        assertEquals(pending, fx.refunds.findById(pending.id()).orElseThrow());

        fx.gateway.scriptRefundLookups(GatewayResponse.absent());
        assertEquals(new ReconcileReport(1, 0, 1, 0), fx.reconciliation.reconcile());
        Refund failed = fx.refunds.findById(pending.id()).orElseThrow();
        assertEquals("NOT_REFUNDED", failed.failureReason());
        assertEquals(PaymentStatus.SUCCEEDED, fx.payments.findById(pending.paymentId()).orElseThrow().status());
    }

    @Test
    @DisplayName("AC-21: a FAILED refund lookup fails the refund with the reason FAILED")
    void failedRefundLookup() {
        Refund pending = stuckRefund();
        fx.gateway.scriptRefundLookups(PaymentTestFixture.refundFailed("re_8"));
        fx.setNow(AT_CUTOFF);

        assertEquals(new ReconcileReport(1, 0, 1, 0), fx.reconciliation.reconcile());

        Refund failed = fx.refunds.findById(pending.id()).orElseThrow();
        assertEquals(RefundStatus.FAILED, failed.status());
        assertEquals("FAILED", failed.failureReason());
        assertEquals("re_8", failed.gatewayRefundId());
    }

    @Test
    @DisplayName("AC-21: a refund closed elsewhere during the lookup counts only as checked")
    void refundClosedElsewhere() {
        Refund pending = stuckRefund();
        fx.gateway.scriptRefundLookups(PaymentTestFixture.refundSucceeded("re_7"));
        fx.gateway.onCall(operation -> fx.refunds.put(new Refund(pending.id(), pending.paymentId(),
                pending.idempotencyKey(), pending.amount(), RefundStatus.FAILED, null, "FAILED", T0, T0)));
        fx.setNow(AT_CUTOFF);

        assertEquals(new ReconcileReport(1, 0, 0, 0), fx.reconciliation.reconcile());
    }

    private Payment stuckPayment(Invoice invoice) {
        fx.gateway.scriptCharges(GatewayResponse.unavailable());
        return fx.pay(invoice, "pay-1");
    }

    private Refund stuckRefund() {
        fx.gateway.scriptCharges(PaymentTestFixture.succeeded("ch_1"));
        Payment paid = fx.pay(fx.openInvoice(), "pay-1");
        fx.gateway.scriptRefunds(GatewayResponse.unavailable());
        return fx.refundService.refund(new RefundCommand(paid.id(), "ref-1", "30.00")).refund();
    }
}
