package com.example.billing.adapter.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.billing.domain.OutboxEntry;
import com.example.billing.domain.OutboxEvent;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class LoggingOutboxEventPublisherTest {

    @Test
    @DisplayName("AC-30: the log publisher writes a line with id, seq, eventType, aggregate and payload")
    void writesLogLine(CapturedOutput output) {
        OutboxEvent event = new OutboxEvent("evt-id-1", "INVOICE", "inv-1", "INVOICE_PAID",
                Map.of("invoiceId", "inv-1"), Instant.parse("2027-03-10T12:00:00Z"));

        new LoggingOutboxEventPublisher().publish(new OutboxEntry(42L, event));

        assertThat(output.getOut()).contains("id=evt-id-1 seq=42 eventType=INVOICE_PAID aggregateType=INVOICE "
                + "aggregateId=inv-1 payload={invoiceId=inv-1}");
    }
}
