package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.AuditEvent;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class RefundServiceTest {

    private final PaymentTestFixture fx = new PaymentTestFixture();
    private final Invoice invoice = fx.openInvoice();
    private final Payment payment = fx.pay(invoice, "pay-1");

    @Tag("risk-money")
    @Test
    @DisplayName("AC-23: successful refunds raise refundedAmount, move the payment to PARTIALLY_REFUNDED and REFUNDED")
    void refundsPaymentInParts() {
        RefundResult first = refund("ref-1", "30.00");

        Refund refund = first.refund();
        assertFalse(first.replayed());
        assertEquals(payment.id(), refund.paymentId());
        assertEquals("30.00", refund.amount().toString());
        assertEquals(RefundStatus.SUCCEEDED, refund.status());
        assertEquals("re_1", refund.gatewayRefundId());
        assertNull(refund.failureReason());
        assertEquals(T0, refund.createdAt());
        assertEquals(T0, refund.updatedAt());
        assertEquals(List.of(new GatewayRefundRequest(refund.id(), "ch_1", refund.amount())),
                fx.gateway.refundRequests);
        Payment partially = fx.payments.findById(payment.id()).orElseThrow();
        assertEquals("30.00", partially.refundedAmount().toString());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, partially.status());
        assertEquals(T0, partially.updatedAt());
        OutboxEvent event = fx.outbox.events().get(1);
        assertEquals(List.of("PAYMENT", payment.id(), "PAYMENT_REFUNDED"),
                List.of(event.aggregateType(), event.aggregateId(), event.eventType()));
        assertEquals(Map.of("paymentId", payment.id(), "refundId", refund.id(), "amount", "30.00",
                "refundedTotal", "30.00"), event.payload());
        AuditEvent audit = fx.billing.auditService.listByEntity("PAYMENT", payment.id()).get(1);
        assertEquals("PAYMENT_REFUNDED", audit.eventType());
        assertEquals("refundId=" + refund.id() + ",amount=30.00,refundedTotal=30.00", audit.payload());
        assertEquals(InvoiceStatus.PAID, fx.invoice(invoice.id()).status());

        refund("ref-2", "90.50");
        Payment refunded = fx.payments.findById(payment.id()).orElseThrow();
        assertEquals("120.50", refunded.refundedAmount().toString());
        assertEquals(PaymentStatus.REFUNDED, refunded.status());
        assertEquals("120.50", fx.outbox.events().get(2).payload().get("refundedTotal"));

        BillingException closed = assertThrows(BillingException.class, () -> refund("ref-3", "0.01"));
        assertEquals("PAYMENT_NOT_REFUNDABLE", closed.code());
        assertEquals("REFUNDED", closed.detail());
    }

    @Test
    @DisplayName("AC-24: a FAILED refund answer fails the refund and leaves the payment unchanged")
    void failedRefundKeepsPayment() {
        fx.gateway.scriptRefunds(PaymentTestFixture.refundFailed("re_2"));

        Refund refund = refund("ref-1", "30.00").refund();

        assertEquals(RefundStatus.FAILED, refund.status());
        assertEquals("FAILED", refund.failureReason());
        assertEquals("re_2", refund.gatewayRefundId());
        assertEquals(payment, fx.payments.findById(payment.id()).orElseThrow());
        assertEquals(1, fx.outbox.events().size());
    }

    @ParameterizedTest(name = "gateway {0}")
    @ValueSource(ints = {400, 409, 422})
    @DisplayName("AC-24: a rejection 400, 409 or 422 fails the refund after one call")
    void rejectedRefund(int httpStatus) {
        fx.gateway.scriptRefunds(GatewayResponse.rejected(httpStatus));

        Refund refund = refund("ref-1", "30.00").refund();

        assertEquals(1, fx.gateway.refundRequests.size());
        assertEquals(RefundStatus.FAILED, refund.status());
        assertEquals("GATEWAY_REJECTED:" + httpStatus, refund.failureReason());
        assertNull(refund.gatewayRefundId());
        assertEquals(payment, fx.payments.findById(payment.id()).orElseThrow());
    }

    @Test
    @DisplayName("AC-24: a transient failure, then success makes two calls with one idempotency key")
    void retriedRefundSucceeds() {
        fx.gateway.scriptRefunds(GatewayResponse.unavailable(), PaymentTestFixture.refundSucceeded("re_1"));

        Refund refund = refund("ref-1", "30.00").refund();

        assertEquals(2, fx.gateway.refundRequests.size());
        assertEquals(fx.gateway.refundRequests.get(0), fx.gateway.refundRequests.get(1));
        assertEquals(RefundStatus.SUCCEEDED, refund.status());
    }

    @Test
    @DisplayName("AC-24: exhausted retries leave the refund PENDING and the payment unchanged")
    void exhaustedRefundStaysPending() {
        fx.gateway.scriptRefunds(GatewayResponse.unavailable());

        RefundResult result = refund("ref-1", "30.00");

        assertEquals(3, fx.gateway.refundRequests.size());
        assertEquals(RefundStatus.PENDING, result.refund().status());
        assertFalse(result.replayed());
        assertEquals(payment, fx.payments.findById(payment.id()).orElseThrow());
        assertEquals(1, fx.outbox.events().size());
    }

    @Test
    @DisplayName("AC-24: a refund left PENDING by transient failures is not rewritten: updatedAt stays at its creation")
    void pendingRefundIsNotRewritten() {
        fx.gateway.scriptRefunds(GatewayResponse.unavailable());
        fx.gateway.onCall(operation -> fx.setNow(T0.plusSeconds(1)));

        Refund pending = refund("ref-1", "30.00").refund();

        assertEquals(RefundStatus.PENDING, pending.status());
        assertEquals(T0, pending.updatedAt());
        assertNull(pending.gatewayRefundId());
    }

    @Tag("risk-replay")
    @Test
    @DisplayName("AC-25: a replay with the same amount returns the refund, another amount is IDEMPOTENCY_CONFLICT")
    void replaysRefund() {
        Refund first = refund("ref-1", "30.00").refund();

        RefundResult same = refund("ref-1", "30");
        BillingException conflict = assertThrows(BillingException.class, () -> refund("ref-1", "31.00"));

        assertTrue(same.replayed());
        assertEquals(first, same.refund());
        assertTrue(refund(" ref-1 ", "30.00").replayed());
        assertEquals("IDEMPOTENCY_CONFLICT", conflict.code());
        assertEquals("ref-1", conflict.detail());
        assertEquals(1, fx.gateway.refundRequests.size());
        refund("ref-2", "90.50");
        RefundResult afterRefunded = refund("ref-1", "30.00");
        assertTrue(afterRefunded.replayed());
        assertEquals(first, afterRefunded.refund());
    }

    @ParameterizedTest(name = "amount [{0}]")
    @NullSource
    @ValueSource(strings = {"0.00", "-1.00", "30.001", "abc", "1E+20000000", "1000000000000.00", ""})
    @DisplayName("AC-26: step (a) an invalid amount is VALIDATION amount after the identifiers")
    void invalidAmount(String amount) {
        BillingException refusal = assertThrows(BillingException.class,
                () -> fx.refundService.refund(new RefundCommand("unknown-payment", "ref-1", amount)));

        assertEquals("VALIDATION", refusal.code());
        assertEquals("amount", refusal.detail());
        assertTrue(fx.gateway.refundRequests.isEmpty());
    }

    @Test
    @DisplayName("AC-26: step (a) paymentId and idempotencyKey are checked before the amount; 0.01 passes")
    void validationOrder() {
        assertEquals("paymentId", assertThrows(BillingException.class,
                () -> fx.refundService.refund(new RefundCommand("bad id", null, null))).detail());
        assertEquals("idempotencyKey", assertThrows(BillingException.class,
                () -> fx.refundService.refund(new RefundCommand(payment.id(), "bad key", null))).detail());
        assertEquals("idempotencyKey", assertThrows(BillingException.class,
                () -> fx.refundService.refund(new RefundCommand(payment.id(), "k".repeat(65), "1.00"))).detail());
        assertEquals("0.01", refund("ref-min", "0.01").refund().amount().toString());
    }

    @Test
    @DisplayName("AC-26: step (b) an unknown payment is NOT_FOUND paymentId")
    void unknownPayment() {
        BillingException missing = assertThrows(BillingException.class,
                () -> fx.refundService.refund(new RefundCommand("unknown-payment", "ref-1", "1.00")));

        assertEquals("NOT_FOUND", missing.code());
        assertEquals("unknown-payment", missing.detail());
        assertEquals(0, fx.refunds.size());
    }

    @Tag("risk-state")
    @Test
    @DisplayName("AC-26: step (d) a PENDING or FAILED payment is PAYMENT_NOT_REFUNDABLE with its status")
    void notRefundablePayment() {
        Invoice pendingInvoice = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.unavailable());
        Payment pending = fx.pay(pendingInvoice, "pay-1");
        Invoice failedInvoice = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.rejected(422));
        Payment failed = fx.pay(failedInvoice, "pay-1");

        BillingException pendingRefusal = assertThrows(BillingException.class,
                () -> fx.refundService.refund(new RefundCommand(pending.id(), "ref-1", "1.00")));
        BillingException failedRefusal = assertThrows(BillingException.class,
                () -> fx.refundService.refund(new RefundCommand(failed.id(), "ref-1", "1.00")));

        assertEquals("PAYMENT_NOT_REFUNDABLE", pendingRefusal.code());
        assertEquals("PENDING", pendingRefusal.detail());
        assertEquals("FAILED", failedRefusal.detail());
        assertEquals(0, fx.refunds.size());
    }

    @Tag("risk-money")
    @Test
    @DisplayName("AC-26: step (e) successful and pending refunds leave 40.50: 40.51 exceeds it, 40.50 passes")
    void remainingAmount() {
        refund("ref-1", "30.00");
        fx.gateway.scriptRefunds(GatewayResponse.unavailable());
        refund("ref-2", "50.00");
        fx.gateway.scriptRefunds(PaymentTestFixture.refundSucceeded("re_3"));

        BillingException exceeds = assertThrows(BillingException.class, () -> refund("ref-3", "40.51"));
        Refund exact = refund("ref-4", "40.50").refund();

        assertEquals("REFUND_EXCEEDS_PAYMENT", exceeds.code());
        assertEquals("40.50", exceeds.detail());
        assertEquals(RefundStatus.SUCCEEDED, exact.status());
        assertEquals("70.50", fx.payments.findById(payment.id()).orElseThrow().refundedAmount().toString());
    }

    @Tag("risk-race")
    @Test
    @DisplayName("AC-37: a refund closed by another path before the conditional update changes neither the payment nor the outbox")
    void refundClosedElsewhere() {
        fx.gateway.onCall(operation -> fx.refunds.closeBeforeNextUpdate(failedCopy(
                fx.refunds.findByPayment(payment.id()).get(0))));

        RefundResult result = refund("ref-1", "30.00");

        assertEquals(RefundStatus.FAILED, result.refund().status());
        assertEquals("NOT_REFUNDED", result.refund().failureReason());
        assertEquals(payment, fx.payments.findById(payment.id()).orElseThrow());
        assertEquals(1, fx.outbox.events().size());
        assertEquals(1, fx.billing.auditService.listByEntity("PAYMENT", payment.id()).size());
    }

    @Test
    @DisplayName("AC-27: refunds of a payment are listed in write order; unknown and invalid payments are refused")
    void listsRefunds() {
        Refund first = refund("ref-1", "30.00").refund();
        Refund second = refund("ref-2", "20.00").refund();

        assertEquals(List.of(first, second), fx.refundService.listByPayment(payment.id()));
        assertEquals("missing", assertThrows(BillingException.class,
                () -> fx.refundService.listByPayment("missing")).detail());
        assertEquals("paymentId", assertThrows(BillingException.class,
                () -> fx.refundService.listByPayment("bad id")).detail());
    }

    @Test
    @DisplayName("AC-23: a refund locks the row of its payment")
    void refundLocksPayment() {
        refund("ref-1", "30.00");

        assertTrue(fx.payments.lockedIds().contains(payment.id()));
    }

    private RefundResult refund(String key, String amount) {
        return fx.refundService.refund(new RefundCommand(payment.id(), key, amount));
    }

    private static Refund failedCopy(Refund refund) {
        return new Refund(refund.id(), refund.paymentId(), refund.idempotencyKey(), refund.amount(),
                RefundStatus.FAILED, null, "NOT_REFUNDED", refund.createdAt(), refund.updatedAt());
    }
}
