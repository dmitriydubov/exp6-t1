package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Reply;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

@PaymentApiTest
@ExtendWith(OutputCaptureExtension.class)
class OutboxApiTest extends StubbedPaymentApiSupport {

    @Tag("risk-order")
    @Test
    @DisplayName("AC-30: the background job publishes INVOICE_PAID within 5 s at the clock moment and logs it")
    void publishesInBackground(CapturedOutput output) {
        InvoiceRef invoice = openInvoice();
        pay(invoice, "pay-1");
        String eventId = jdbc.sql("SELECT id FROM outbox_events WHERE aggregate_id = :id AND event_type = 'INVOICE_PAID'")
                .param("id", invoice.id()).query(String.class).single();
        clock.set(T0.plusSeconds(1));

        await().atMost(Duration.ofSeconds(5)).until(() -> publishedAt(eventId) != null);

        assertThat(publishedAt(eventId).toInstant()).isIn(T0, T0.plusSeconds(1));
        await().atMost(Duration.ofSeconds(2)).until(() -> output.getOut().contains("id=" + eventId));
        assertThat(output.getOut()).contains("id=" + eventId + " seq=").contains("eventType=INVOICE_PAID");
    }

    @Tag("risk-order")
    @Test
    @DisplayName("AC-31: outbox columns follow the contract; payloads hold exactly their fields; seq grows in write order")
    void outboxContract() {
        InvoiceRef paidInvoice = openInvoice();
        String paymentId = pay(paidInvoice, "pay-1").text("id");
        InvoiceRef declinedInvoice = openInvoice();
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_3", "DECLINED", "insufficient_funds")));
        String failedId = pay(declinedInvoice, "pay-1").text("id");
        refund(paymentId, "ref-1", "30.00");

        assertEquals(List.of(
                "id|CHARACTER VARYING|64|NO", "seq|BIGINT||NO", "aggregate_type|CHARACTER VARYING|64|NO",
                "aggregate_id|CHARACTER VARYING|64|NO", "event_type|CHARACTER VARYING|64|NO",
                "payload|CHARACTER VARYING|4000|NO", "created_at|TIMESTAMP WITH TIME ZONE||NO",
                "published_at|TIMESTAMP WITH TIME ZONE||YES"), columns());
        List<Long> seqs = jdbc.sql("SELECT seq FROM outbox_events WHERE aggregate_id IN (:a, :b, :c) ORDER BY created_at, seq")
                .param("a", paidInvoice.id()).param("b", failedId).param("c", paymentId).query(Long.class).list();
        assertEquals(3, seqs.size());
        assertThat(seqs).isSorted();
        assertEquals(List.of("INVOICE_PAID", "PAYMENT_FAILED", "PAYMENT_REFUNDED"),
                jdbc.sql("SELECT event_type FROM outbox_events WHERE aggregate_id IN (:a, :b, :c) ORDER BY seq")
                        .param("a", paidInvoice.id()).param("b", failedId).param("c", paymentId)
                        .query(String.class).list());
        JsonNode paid = outboxPayload(paidInvoice.id(), "INVOICE_PAID");
        assertEquals(Set.of("invoiceId", "accountId", "subscriptionId", "paymentId", "amount", "paidAt"), keys(paid));
        assertEquals("120.50", paid.get("amount").asString());
        assertTrue(paid.get("amount").isString());
        assertEquals("2027-03-10T12:00:00Z", paid.get("paidAt").asString());
        assertEquals(Set.of("paymentId", "invoiceId", "reason"), keys(outboxPayload(failedId, "PAYMENT_FAILED")));
        JsonNode refunded = outboxPayload(paymentId, "PAYMENT_REFUNDED");
        assertEquals(Set.of("paymentId", "refundId", "amount", "refundedTotal"), keys(refunded));
        assertEquals(Map.of("amount", "30.00", "refundedTotal", "30.00"),
                Map.of("amount", refunded.get("amount").asString(), "refundedTotal",
                        refunded.get("refundedTotal").asString()));
    }

    private OffsetDateTime publishedAt(String eventId) {
        return jdbc.sql("SELECT published_at FROM outbox_events WHERE id = :id").param("id", eventId)
                .query(OffsetDateTime.class).optional().orElse(null);
    }

    private List<String> columns() {
        return jdbc.sql("SELECT column_name, data_type, character_maximum_length, is_nullable "
                        + "FROM information_schema.columns WHERE table_name = 'outbox_events' ORDER BY ordinal_position")
                .query((rs, row) -> rs.getString(1) + "|" + rs.getString(2).toUpperCase(Locale.ROOT) + "|"
                        + (rs.getObject(3) == null ? "" : rs.getString(3)) + "|" + rs.getString(4))
                .list();
    }

    private static Set<String> keys(JsonNode node) {
        Set<String> keys = new TreeSet<>();
        node.properties().forEach(entry -> keys.add(entry.getKey()));
        return keys;
    }
}
