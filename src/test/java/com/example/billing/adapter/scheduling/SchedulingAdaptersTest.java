package com.example.billing.adapter.scheduling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.GatewayResponse;
import com.example.billing.application.OutboxPublisher;
import com.example.billing.application.PaymentTestFixture;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class SchedulingAdaptersTest {

    @Test
    @DisplayName("AC-22: the reconciliation job runs the reconciliation of stuck payments")
    void reconciliationJobReconciles() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.gateway.scriptCharges(GatewayResponse.unavailable());
        Payment pending = fx.pay(fx.openInvoice(), "pay-1");
        fx.gateway.scriptChargeLookups(PaymentTestFixture.succeeded("ch_7"));
        fx.setNow(Instant.parse("2027-03-10T12:15:00Z"));

        new ReconciliationJob(fx.reconciliation).run();

        assertEquals(PaymentStatus.SUCCEEDED, fx.payments.findById(pending.id()).orElseThrow().status());
    }

    @Test
    @DisplayName("AC-30: the publishing job publishes pending outbox events")
    void publishingJobPublishes() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.pay(fx.openInvoice(), "pay-1");
        List<Long> published = new ArrayList<>();
        OutboxPublisher publisher = new OutboxPublisher(fx.outbox, entry -> published.add(entry.seq()), fx.billing.clock);

        new OutboxPublishingJob(publisher).run();

        assertEquals(List.of(1L), published);
        assertEquals(PaymentTestFixture.T0, fx.outbox.publishedAt(fx.outbox.events().get(0).id()));
    }

    @Tag("risk-time")
    @Test
    @DisplayName("AC-8: the production pause waits the requested time; an interrupt ends it and keeps the flag")
    void threadSleepPause() {
        ThreadSleepPause pause = new ThreadSleepPause();

        long started = System.nanoTime();
        assertTrue(pause.await(Duration.ofMillis(50)));
        assertTrue(System.nanoTime() - started >= Duration.ofMillis(50).toNanos());

        Thread.currentThread().interrupt();
        assertFalse(pause.await(Duration.ofSeconds(5)));
        assertTrue(Thread.interrupted());
    }
}
