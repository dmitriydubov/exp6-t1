package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.billing.domain.OutboxEntry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class OutboxPublisherTest {

    private final BillingTestFixture billing = new BillingTestFixture();
    private final InMemoryOutboxRepository outbox = new InMemoryOutboxRepository();
    private final OutboxWriter writer = new OutboxWriter(outbox, billing.ids, billing.clock);
    private final List<Long> published = new ArrayList<>();
    private int failOnSeq;
    private final OutboxPublisher publisher = new OutboxPublisher(outbox, this::publish, billing.clock);

    @Tag("risk-order")
    @Test
    @DisplayName("AC-30: events go to the publisher in seq order and get published_at from the clock")
    void publishesInOrder() {
        appendThree();
        Instant later = T0.plusSeconds(5);
        billing.setNow(later);

        publisher.publishPending();

        assertEquals(List.of(1L, 2L, 3L), published);
        outbox.events().forEach(event -> assertEquals(later, outbox.publishedAt(event.id())));
        publisher.publishPending();
        assertEquals(List.of(1L, 2L, 3L), published);
    }

    @Test
    @DisplayName("AC-30: a publisher failure on the second event stops the batch; the next run starts from it")
    void failureStopsBatch() {
        appendThree();
        failOnSeq = 2;

        assertThrows(IllegalStateException.class, publisher::publishPending);

        assertEquals(T0, outbox.publishedAt(outbox.events().get(0).id()));
        assertNull(outbox.publishedAt(outbox.events().get(1).id()));
        assertNull(outbox.publishedAt(outbox.events().get(2).id()));
        failOnSeq = 0;
        publisher.publishPending();
        assertEquals(List.of(1L, 2L, 3L), published);
        assertEquals(T0, outbox.publishedAt(outbox.events().get(2).id()));
    }

    @Test
    @DisplayName("AC-30: the writer stamps id and created_at and keeps the payload")
    void writerStampsEvent() {
        writer.append("PAYMENT", "p-1", "PAYMENT_FAILED", Map.of("reason", "NOT_CHARGED"));

        assertEquals("id-1", outbox.events().get(0).id());
        assertEquals(T0, outbox.events().get(0).createdAt());
        assertEquals(Map.of("reason", "NOT_CHARGED"), outbox.events().get(0).payload());
        assertEquals(List.of("PAYMENT", "p-1", "PAYMENT_FAILED"), List.of(outbox.events().get(0).aggregateType(),
                outbox.events().get(0).aggregateId(), outbox.events().get(0).eventType()));
    }

    private void appendThree() {
        for (int i = 0; i < 3; i++) {
            writer.append("INVOICE", "inv-" + i, "INVOICE_PAID", Map.of("invoiceId", "inv-" + i));
        }
    }

    private void publish(OutboxEntry entry) {
        if (entry.seq() == failOnSeq) {
            throw new IllegalStateException("broker unavailable");
        }
        published.add(entry.seq());
    }
}
