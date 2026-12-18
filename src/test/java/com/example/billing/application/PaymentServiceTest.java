package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.AuditEvent;
import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PaymentServiceTest {

    private final PaymentTestFixture fx = new PaymentTestFixture();

    @Test
    @DisplayName("AC-1: a SUCCEEDED charge pays the invoice, writes INVOICE_PAID to the outbox and two audit events")
    void succeededChargePaysInvoice() {
        Invoice invoice = fx.openInvoice();

        PaymentResult result = fx.paymentService.pay(new PayInvoiceCommand(invoice.id(), "pay-1"));

        Payment payment = result.payment();
        assertFalse(result.replayed());
        assertEquals(invoice.id(), payment.invoiceId());
        assertEquals(invoice.accountId(), payment.accountId());
        assertEquals("pay-1", payment.idempotencyKey());
        assertEquals("120.50", payment.amount().toString());
        assertEquals("0.00", payment.refundedAmount().toString());
        assertEquals(PaymentStatus.SUCCEEDED, payment.status());
        assertEquals("ch_1", payment.chargeId());
        assertNull(payment.failureReason());
        assertEquals(1, payment.attempts());
        assertEquals(T0, payment.createdAt());
        assertEquals(T0, payment.updatedAt());
        assertEquals(payment, fx.payments.findById(payment.id()).orElseThrow());
        assertEquals(List.of(new ChargeRequest(payment.id(), invoice.id(), invoice.total())), fx.gateway.chargeRequests);
        Invoice paid = fx.invoice(invoice.id());
        assertEquals(InvoiceStatus.PAID, paid.status());
        assertEquals(T0, paid.paidAt());
        OutboxEvent event = fx.outbox.events().get(0);
        assertEquals(1, fx.outbox.events().size());
        assertEquals(List.of("INVOICE", invoice.id(), "INVOICE_PAID"),
                List.of(event.aggregateType(), event.aggregateId(), event.eventType()));
        assertEquals(Map.of("invoiceId", invoice.id(), "accountId", invoice.accountId(),
                "subscriptionId", invoice.subscriptionId(), "paymentId", payment.id(), "amount", "120.50",
                "paidAt", "2027-03-10T12:00:00Z"), event.payload());
        assertEquals(T0, event.createdAt());
        AuditEvent paymentAudit = fx.billing.auditService.listByEntity("PAYMENT", payment.id()).get(0);
        assertEquals("PAYMENT_SUCCEEDED", paymentAudit.eventType());
        assertEquals("invoiceId=" + invoice.id() + ",amount=120.50,chargeId=ch_1", paymentAudit.payload());
        List<AuditEvent> invoiceAudit = fx.billing.auditService.listByEntity("INVOICE", invoice.id());
        assertEquals("INVOICE_PAID", invoiceAudit.get(invoiceAudit.size() - 1).eventType());
        assertEquals("total=120.50", invoiceAudit.get(invoiceAudit.size() - 1).payload());
    }

    @Test
    @DisplayName("AC-4: a DECLINED charge fails the payment, keeps the invoice OPEN and allows a new attempt")
    void declinedChargeFailsPayment() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(PaymentTestFixture.declined("ch_3", "insufficient_funds"));

        Payment failed = fx.pay(invoice, "pay-1");

        assertEquals(PaymentStatus.FAILED, failed.status());
        assertEquals("DECLINED:insufficient_funds", failed.failureReason());
        assertEquals("ch_3", failed.chargeId());
        assertEquals(1, failed.attempts());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertNull(fx.invoice(invoice.id()).paidAt());
        OutboxEvent event = fx.outbox.events().get(0);
        assertEquals(List.of("PAYMENT", failed.id(), "PAYMENT_FAILED"),
                List.of(event.aggregateType(), event.aggregateId(), event.eventType()));
        assertEquals(Map.of("paymentId", failed.id(), "invoiceId", invoice.id(), "reason",
                "DECLINED:insufficient_funds"), event.payload());
        assertTrue(fx.billing.auditService.listByEntity("PAYMENT", failed.id()).isEmpty());

        fx.gateway.scriptCharges(PaymentTestFixture.succeeded("ch_1"));
        assertEquals(PaymentStatus.SUCCEEDED, fx.pay(invoice, "pay-2").status());
    }

    @Test
    @DisplayName("AC-4: a DECLINED charge without a decline code has the reason DECLINED:")
    void declinedWithoutCode() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(PaymentTestFixture.declined("ch_3", null));

        assertEquals("DECLINED:", fx.pay(invoice, "pay-1").failureReason());
    }

    @ParameterizedTest(name = "gateway {0}")
    @ValueSource(ints = {400, 409, 422})
    @DisplayName("AC-5: a rejection 400, 409 or 422 fails the payment after one call")
    void rejectionFailsWithoutRetry(int httpStatus) {
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.rejected(httpStatus));

        Payment failed = fx.pay(invoice, "pay-1");

        assertEquals(1, fx.gateway.chargeRequests.size());
        assertEquals(PaymentStatus.FAILED, failed.status());
        assertEquals("GATEWAY_REJECTED:" + httpStatus, failed.failureReason());
        assertNull(failed.chargeId());
        assertEquals(1, failed.attempts());
        assertEquals("GATEWAY_REJECTED:" + httpStatus, fx.outbox.events().get(0).payload().get("reason"));
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertTrue(fx.pause.durations.isEmpty());
    }

    @Test
    @DisplayName("AC-7: exhausted retries leave the payment PENDING without a charge and the invoice OPEN")
    void exhaustedRetriesLeavePending() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.unavailable());

        PaymentResult result = fx.paymentService.pay(new PayInvoiceCommand(invoice.id(), "pay-1"));

        Payment pending = result.payment();
        assertEquals(3, fx.gateway.chargeRequests.size());
        assertEquals(PaymentStatus.PENDING, pending.status());
        assertNull(pending.chargeId());
        assertNull(pending.failureReason());
        assertEquals(3, pending.attempts());
        assertEquals(pending, fx.payments.findById(pending.id()).orElseThrow());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertTrue(fx.outbox.events().isEmpty());
    }

    @Test
    @DisplayName("AC-7: with max-attempts 1 a transient failure makes one call")
    void singleAttemptPolicy() {
        PaymentTestFixture single = new PaymentTestFixture(new RetryPolicy(1, Duration.ofMillis(200)));
        Invoice invoice = single.openInvoice();
        single.gateway.scriptCharges(GatewayResponse.unavailable());

        Payment pending = single.pay(invoice, "pay-1");

        assertEquals(1, single.gateway.chargeRequests.size());
        assertEquals(1, pending.attempts());
        assertEquals(PaymentStatus.PENDING, pending.status());
        assertTrue(single.pause.durations.isEmpty());
    }

    @Test
    @DisplayName("AC-3: a PENDING charge keeps the payment PENDING with its chargeId and writes nothing else")
    void pendingChargeKeepsChargeId() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(PaymentTestFixture.pendingCharge("ch_2"));

        Payment pending = fx.pay(invoice, "pay-1");

        assertEquals(PaymentStatus.PENDING, pending.status());
        assertEquals("ch_2", pending.chargeId());
        assertEquals(1, pending.attempts());
        assertTrue(fx.outbox.events().isEmpty());
        assertTrue(fx.billing.auditService.listByEntity("PAYMENT", pending.id()).isEmpty());
    }

    @Tag("risk-replay")
    @Tag("risk-state")
    @Test
    @DisplayName("AC-10: a replay returns the current payment without calling the gateway, also after the invoice is PAID")
    void replayReturnsCurrentState() {
        Invoice paidInvoice = fx.openInvoice();
        Payment succeeded = fx.pay(paidInvoice, "pay-1");
        Invoice declinedInvoice = fx.openInvoice();
        fx.gateway.scriptCharges(PaymentTestFixture.declined("ch_3", "card_declined"));
        Payment failed = fx.pay(declinedInvoice, "pay-1");
        int outboxRows = fx.outbox.events().size();

        PaymentResult replayPaid = fx.paymentService.pay(new PayInvoiceCommand(paidInvoice.id(), " pay-1 "));
        PaymentResult replayFailed = fx.paymentService.pay(new PayInvoiceCommand(declinedInvoice.id(), "pay-1"));

        assertTrue(replayPaid.replayed());
        assertEquals(succeeded, replayPaid.payment());
        assertTrue(replayFailed.replayed());
        assertEquals(failed, replayFailed.payment());
        assertEquals(2, fx.gateway.chargeRequests.size());
        assertEquals(outboxRows, fx.outbox.events().size());
        assertEquals(1, fx.billing.auditService.listByEntity("PAYMENT", succeeded.id()).size());
    }

    @ParameterizedTest(name = "key [{0}]")
    @ValueSource(strings = {"", "   ", "bad key", "k12345678901234567890123456789012345678901234567890123456789012345"})
    @DisplayName("AC-11: step (a) an invalid idempotency key is VALIDATION idempotencyKey before the invoice lookup")
    void invalidKeyIsRejectedFirst(String key) {
        BillingException unknownInvoice = assertThrows(BillingException.class,
                () -> fx.paymentService.pay(new PayInvoiceCommand("unknown-invoice", key)));

        assertEquals("VALIDATION", unknownInvoice.code());
        assertEquals("idempotencyKey", unknownInvoice.detail());
        assertTrue(fx.gateway.chargeRequests.isEmpty());
    }

    @Test
    @DisplayName("AC-11: step (a) a missing key, an invalid invoiceId and a 64-character key")
    void validationOrderOfPaymentFields() {
        Invoice invoice = fx.openInvoice();

        BillingException noKey = assertThrows(BillingException.class,
                () -> fx.paymentService.pay(new PayInvoiceCommand(invoice.id(), null)));
        BillingException badInvoice = assertThrows(BillingException.class,
                () -> fx.paymentService.pay(new PayInvoiceCommand("bad id", null)));
        Payment longKey = fx.pay(invoice, "k".repeat(64));

        assertEquals("idempotencyKey", noKey.detail());
        assertEquals("invoiceId", badInvoice.detail());
        assertEquals("VALIDATION", badInvoice.code());
        assertEquals("k".repeat(64), longKey.idempotencyKey());
    }

    @Test
    @DisplayName("AC-11: step (b) an unknown invoice is NOT_FOUND invoiceId")
    void unknownInvoiceIsNotFound() {
        BillingException missing = assertThrows(BillingException.class,
                () -> fx.paymentService.pay(new PayInvoiceCommand("unknown-invoice", "pay-1")));

        assertEquals("NOT_FOUND", missing.code());
        assertEquals("unknown-invoice", missing.detail());
        assertEquals(0, fx.payments.size());
    }

    @Tag("risk-state")
    @Test
    @DisplayName("AC-11: step (d) a PAID or VOID invoice is INVOICE_NOT_OPEN with its status")
    void closedInvoiceIsNotOpen() {
        Invoice paid = fx.openInvoice();
        fx.billing.invoiceService.pay(paid.id());
        Invoice voided = fx.openInvoice();
        fx.billing.invoiceService.voidInvoice(voided.id());

        BillingException paidRefusal = assertThrows(BillingException.class, () -> fx.pay(paid, "pay-1"));
        BillingException voidRefusal = assertThrows(BillingException.class, () -> fx.pay(voided, "pay-1"));

        assertEquals("INVOICE_NOT_OPEN", paidRefusal.code());
        assertEquals("PAID", paidRefusal.detail());
        assertEquals("VOID", voidRefusal.detail());
        assertTrue(fx.gateway.chargeRequests.isEmpty());
        assertEquals(0, fx.payments.size());
    }

    @Tag("risk-state")
    @Test
    @DisplayName("AC-11: step (e) a PENDING payment with another key is PAYMENT_IN_PROGRESS with its id")
    void pendingPaymentBlocksAnotherKey() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.unavailable());
        Payment pending = fx.pay(invoice, "pay-1");

        BillingException inProgress = assertThrows(BillingException.class, () -> fx.pay(invoice, "pay-2"));

        assertEquals("PAYMENT_IN_PROGRESS", inProgress.code());
        assertEquals(pending.id(), inProgress.detail());
        assertEquals(3, fx.gateway.chargeRequests.size());
        assertEquals(1, fx.payments.size());
    }

    @Test
    @DisplayName("AC-11: opening a payment locks the invoice row first")
    void openingLocksInvoice() {
        Invoice invoice = fx.openInvoice();

        fx.pay(invoice, "pay-1");

        assertEquals(1, fx.payments.findByInvoice(invoice.id()).size());
        assertEquals(List.of(invoice.id()), fx.paymentQueries.listByInvoice(invoice.id()).stream()
                .map(Payment::invoiceId).toList());
    }

    @Tag("risk-race")
    @Tag("risk-state")
    @Test
    @DisplayName("AC-37: a payment closed by another path before the conditional update is answered as it is, nothing else is written")
    void closedElsewhereWritesNothing() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.onCall(operation -> fx.payments.closeBeforeNextUpdate(failedCopy(fx.payments.findByInvoice(
                invoice.id()).get(0))));

        PaymentResult result = fx.paymentService.pay(new PayInvoiceCommand(invoice.id(), "pay-1"));

        assertFalse(result.replayed());
        assertEquals(PaymentStatus.FAILED, result.payment().status());
        assertEquals("NOT_CHARGED", result.payment().failureReason());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertTrue(fx.outbox.events().isEmpty());
        assertTrue(fx.billing.auditService.listByEntity("PAYMENT", result.payment().id()).isEmpty());
    }

    @Tag("risk-state")
    @Test
    @DisplayName("AC-37: settling a payment that is no longer PENDING returns empty and writes nothing")
    void settleSkipsClosedPayment() {
        Invoice invoice = fx.openInvoice();
        Payment paid = fx.pay(invoice, "pay-1");
        int outboxRows = fx.outbox.events().size();

        assertTrue(fx.paymentSettlement.settle(paid, ChargeVerdict.paid("ch_9"))
                .isEmpty());
        assertEquals(outboxRows, fx.outbox.events().size());
        assertEquals("ch_1", fx.payments.findById(paid.id()).orElseThrow().chargeId());
    }

    @Test
    @DisplayName("AC-12: reading payments validates the identifiers and answers NOT_FOUND for unknown ones")
    void readsPayments() {
        Invoice invoice = fx.openInvoice();
        Payment payment = fx.pay(invoice, "pay-1");

        assertEquals(payment, fx.paymentQueries.getPayment(payment.id()));
        assertEquals(List.of(payment), fx.paymentQueries.listByInvoice(invoice.id()));
        assertEquals("paymentId", assertThrows(BillingException.class,
                () -> fx.paymentQueries.getPayment("bad id")).detail());
        assertEquals("missing", assertThrows(BillingException.class,
                () -> fx.paymentQueries.getPayment("missing")).detail());
        assertEquals("invoiceId", assertThrows(BillingException.class,
                () -> fx.paymentQueries.listByInvoice("bad id")).detail());
        assertEquals("missing", assertThrows(BillingException.class,
                () -> fx.paymentQueries.listByInvoice("missing")).detail());
    }

    @Tag("risk-contract")
    @Tag("risk-state")
    @Test
    @DisplayName("AC-13: manual pay and void are PAYMENT_IN_PROGRESS while a payment is PENDING and unchanged otherwise")
    void manualPayAndVoidRespectPendingPayment() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.unavailable());
        Payment pending = fx.pay(invoice, "pay-1");

        BillingException pay = assertThrows(BillingException.class, () -> fx.billing.invoiceService.pay(invoice.id()));
        BillingException voided = assertThrows(BillingException.class,
                () -> fx.billing.invoiceService.voidInvoice(invoice.id()));

        assertEquals("PAYMENT_IN_PROGRESS", pay.code());
        assertEquals(pending.id(), pay.detail());
        assertEquals("PAYMENT_IN_PROGRESS", voided.code());
        assertEquals(pending.id(), voided.detail());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());

        Invoice failedOnly = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.rejected(422));
        fx.pay(failedOnly, "pay-1");
        Invoice manuallyPaid = fx.billing.invoiceService.pay(failedOnly.id());
        assertEquals(InvoiceStatus.PAID, manuallyPaid.status());
        assertEquals(T0, manuallyPaid.paidAt());
        assertEquals("INVOICE_NOT_OPEN", assertThrows(BillingException.class,
                () -> fx.billing.invoiceService.pay(failedOnly.id())).code());
        Invoice withoutPayments = fx.openInvoice();
        assertEquals(InvoiceStatus.VOID, fx.billing.invoiceService.voidInvoice(withoutPayments.id()).status());
        assertEquals(1, fx.outbox.events().size());
        assertEquals("PAYMENT_FAILED", fx.outbox.events().get(0).eventType());
    }

    @Test
    @DisplayName("AC-1: an invoice that left OPEN during the charge is not paid twice and gets no INVOICE_PAID")
    void invoiceClosedDuringChargeIsNotPaidAgain() {
        Invoice invoice = fx.openInvoice();
        fx.gateway.onCall(operation -> fx.billing.invoices.updateStatus(invoice.id(), InvoiceStatus.VOID, null));

        Payment payment = fx.pay(invoice, "pay-1");

        assertEquals(PaymentStatus.SUCCEEDED, payment.status());
        assertEquals(InvoiceStatus.VOID, fx.invoice(invoice.id()).status());
        assertTrue(fx.outbox.events().isEmpty());
        assertEquals("PAYMENT_SUCCEEDED",
                fx.billing.auditService.listByEntity("PAYMENT", payment.id()).get(0).eventType());
    }

    private static Payment failedCopy(Payment payment) {
        return new Payment(payment.id(), payment.invoiceId(), payment.accountId(), payment.idempotencyKey(),
                payment.amount(), payment.refundedAmount(), PaymentStatus.FAILED, null, "NOT_CHARGED",
                payment.attempts(), payment.createdAt(), payment.updatedAt());
    }
}
