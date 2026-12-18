package com.example.billing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-time")
class ClockUsageTest {

    private static final Instant MOMENT = Instant.parse("2031-07-04T08:15:30Z");

    @Test
    @DisplayName("AC-39: payment, refund, invoice, outbox and audit moments come from the Clock bean")
    void momentsComeFromClock() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice();
        fx.setNow(MOMENT);

        Payment payment = fx.pay(invoice, "pay-1");
        Refund refund = fx.refundService.refund(new RefundCommand(payment.id(), "ref-1", "1.00")).refund();

        assertEquals(List.of(MOMENT, MOMENT), List.of(payment.createdAt(), payment.updatedAt()));
        assertEquals(List.of(MOMENT, MOMENT), List.of(refund.createdAt(), refund.updatedAt()));
        assertEquals(MOMENT, fx.invoice(invoice.id()).paidAt());
        fx.outbox.events().forEach(event -> assertEquals(MOMENT, event.createdAt()));
        assertEquals(MOMENT, fx.billing.auditService.listByEntity("PAYMENT", payment.id()).get(1).occurredAt());
    }

    @Test
    @DisplayName("AC-39: production code reads neither Instant.now() nor System.currentTimeMillis()")
    void noSystemTimeInProductionCode() throws IOException {
        try (Stream<Path> sources = Files.walk(Path.of("src/main/java"))) {
            List<Path> offenders = sources.filter(path -> path.toString().endsWith(".java"))
                    .filter(ClockUsageTest::readsSystemTime)
                    .toList();
            assertThat(offenders).isEmpty();
        }
    }

    private static boolean readsSystemTime(Path source) {
        try {
            String text = Files.readString(source);
            return text.contains("Instant.now(") || text.contains("System.currentTimeMillis(")
                    || text.contains("LocalDateTime.now(") || text.contains("LocalDate.now(");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
