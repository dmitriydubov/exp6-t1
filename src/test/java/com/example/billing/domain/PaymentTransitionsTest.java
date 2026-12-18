package com.example.billing.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class PaymentTransitionsTest {

    private static final Instant T0 = Instant.parse("2027-03-10T12:00:00Z");
    private static final Instant T1 = Instant.parse("2027-03-10T12:30:00Z");
    private static final Invoice INVOICE = new Invoice("inv-1", "sub-1", "acc-1", InvoiceKind.RECURRING,
            LocalDate.parse("2027-03-01"), LocalDate.parse("2027-04-01"), List.of(), Money.parse("120.50"),
            Money.parse("120.50"), InvoiceStatus.OPEN, T0, null);

    @Test
    @DisplayName("AC-1: a new payment is PENDING for the invoice total with no calls, no charge and no refunds")
    void opensPendingPayment() {
        Payment payment = PaymentTransitions.open("pay-id", INVOICE, "pay-1", T0);

        assertEquals(new Payment("pay-id", "inv-1", "acc-1", "pay-1", Money.parse("120.50"), Money.ZERO,
                PaymentStatus.PENDING, null, null, 0, T0, T0), payment);
    }

    @Test
    @DisplayName("AC-17: settling keeps identity and creation time, takes status, reason and attempts, keeps a known charge")
    void settlesPayment() {
        Payment pending = PaymentTransitions.settle(PaymentTransitions.open("pay-id", INVOICE, "pay-1", T0),
                ChargeVerdict.pending("ch_2"), 1, T0);

        Payment failed = PaymentTransitions.settle(pending, ChargeVerdict.notCharged(), 1, T1);
        Payment paid = PaymentTransitions.settle(pending, ChargeVerdict.paid("ch_9"), 3, T1);

        assertEquals(new Payment("pay-id", "inv-1", "acc-1", "pay-1", Money.parse("120.50"), Money.ZERO,
                PaymentStatus.FAILED, "ch_2", "NOT_CHARGED", 1, T0, T1), failed);
        assertEquals("ch_9", paid.chargeId());
        assertEquals(3, paid.attempts());
        assertEquals(PaymentStatus.SUCCEEDED, paid.status());
        assertNull(paid.failureReason());
    }

    @Tag("risk-money")
    @Test
    @DisplayName("AC-23: refunds accumulate; the payment is REFUNDED exactly when the refunded amount equals its amount")
    void refundsPayment() {
        Payment paid = PaymentTransitions.settle(PaymentTransitions.open("pay-id", INVOICE, "pay-1", T0),
                ChargeVerdict.paid("ch_1"), 1, T0);

        Payment partially = PaymentTransitions.refund(paid, Money.parse("30.00"), T1);
        Payment refunded = PaymentTransitions.refund(partially, Money.parse("90.50"), T1);

        assertEquals(new Payment("pay-id", "inv-1", "acc-1", "pay-1", Money.parse("120.50"), Money.parse("30.00"),
                PaymentStatus.PARTIALLY_REFUNDED, "ch_1", null, 1, T0, T1), partially);
        assertEquals(PaymentStatus.REFUNDED, refunded.status());
        assertEquals("120.50", refunded.refundedAmount().toString());
        assertEquals("40.50", PaymentTransitions.refundable(partially, Money.parse("50.00")).toString());
    }

    @Test
    @DisplayName("AC-8: verdicts carry the failure reasons of the card")
    void verdictReasons() {
        assertEquals(new ChargeVerdict(PaymentStatus.FAILED, "ch_3", "DECLINED:insufficient_funds"),
                ChargeVerdict.declined("ch_3", "insufficient_funds"));
        assertEquals(new ChargeVerdict(PaymentStatus.FAILED, null, "GATEWAY_REJECTED:409"), ChargeVerdict.rejected(409));
        assertEquals(new ChargeVerdict(PaymentStatus.PENDING, null, null), ChargeVerdict.unknown());
        assertEquals(new RefundVerdict(RefundStatus.FAILED, "re_2", "FAILED"), RefundVerdict.failed("re_2"));
        assertEquals(new RefundVerdict(RefundStatus.FAILED, null, "GATEWAY_REJECTED:400"), RefundVerdict.rejected(400));
        assertEquals(new RefundVerdict(RefundStatus.FAILED, null, "NOT_REFUNDED"), RefundVerdict.notRefunded());
        assertEquals(new RefundVerdict(RefundStatus.PENDING, null, null), RefundVerdict.unknown());
        assertEquals(new RefundVerdict(RefundStatus.SUCCEEDED, "re_1", null), RefundVerdict.succeeded("re_1"));
    }

    @Test
    @DisplayName("AC-23: a refund opens PENDING and settles with the gateway refund and the reason")
    void refundTransitions() {
        RefundIntent intent = new RefundIntent("pay-id", "ref-1", Money.parse("30"));
        Refund opened = RefundTransitions.open("ref-id", intent, T0);
        Refund settled = RefundTransitions.settle(opened, RefundVerdict.failed("re_2"), T1);

        assertEquals(new Refund("ref-id", intent, RefundStatus.PENDING, null, null, T0, T0), opened);
        assertEquals(new Refund("ref-id", intent, RefundStatus.FAILED, "re_2", "FAILED", T0, T1), settled);
        assertEquals(List.of("pay-id", "ref-1", "30.00"),
                List.of(settled.paymentId(), settled.idempotencyKey(), settled.amount().toString()));
    }

    @Test
    @DisplayName("AC-17: webhook event types map to verdicts by their wire names")
    void gatewayEvents() {
        GatewayEvent declined = new GatewayEvent("evt", GatewayEventType.CHARGE_DECLINED, "ch_9", "pay-id", T0,
                Optional.empty());

        assertEquals(Optional.of(GatewayEventType.CHARGE_SUCCEEDED), GatewayEventType.fromWireName("charge.succeeded"));
        assertEquals(Optional.empty(), GatewayEventType.fromWireName("charge.refunded"));
        assertEquals("charge.declined", GatewayEventType.CHARGE_DECLINED.wireName());
        assertEquals(ChargeVerdict.declined("ch_9", ""), declined.verdict());
    }

    @Test
    @DisplayName("AC-31: outbox payloads hold exactly the fields of their event")
    void outboxPayloads() {
        Payment paid = PaymentTransitions.settle(PaymentTransitions.open("pay-id", INVOICE, "pay-1", T0),
                ChargeVerdict.paid("ch_1"), 1, T0);
        Invoice paidInvoice = InvoiceCalculator.markPaid(INVOICE, T1);

        assertEquals(List.of("invoiceId", "accountId", "subscriptionId", "paymentId", "amount", "paidAt"),
                List.copyOf(PaymentEvents.invoicePaid(paidInvoice, paid).keySet()));
        assertEquals("2027-03-10T12:30:00Z", PaymentEvents.invoicePaid(paidInvoice, paid).get("paidAt"));
        assertEquals("sub-1", PaymentEvents.invoicePaid(paidInvoice, paid).get("subscriptionId"));
        OutboxEvent event = new OutboxEvent("e", "INVOICE", "inv-1", "INVOICE_PAID", Map.of("a", "1"), T0);
        assertThrows(UnsupportedOperationException.class, () -> event.payload().put("b", "2"));
        assertThrows(UnsupportedOperationException.class,
                () -> PaymentEvents.paymentFailed(paid).put("x", "y"));
    }
}
