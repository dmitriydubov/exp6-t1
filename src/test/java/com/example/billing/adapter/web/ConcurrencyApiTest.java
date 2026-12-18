package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static com.example.billing.adapter.web.PaymentFlowApiTest.assertRefusal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Reply;
import com.example.billing.application.WebhookSigner;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@PaymentApiTest
@Tag("risk-race")
class ConcurrencyApiTest extends StubbedPaymentApiSupport {

    private static final int THREADS = 10;

    @Autowired
    private PlatformTransactionManager transactions;

    @Tag("risk-replay")
    @Test
    @DisplayName("AC-19: ten identical deliveries give one APPLIED and nine DUPLICATE; one INVOICE_PAID and one audit event")
    void identicalDeliveries() throws Exception {
        InvoiceRef invoice = openInvoice();
        String paymentId = pendingPayment(invoice);
        String body = WebhookSigner.succeeded("evt-" + UUID.randomUUID(), paymentId);

        List<ApiReply> replies = inParallel(THREADS, index -> deliver(body));

        assertEquals(Map.of("APPLIED", 1L, "DUPLICATE", 9L), outcomes(replies));
        assertSettledOnce(invoice, paymentId);
    }

    @Test
    @DisplayName("AC-19: ten deliveries with different event ids give one APPLIED and nine ALREADY_FINAL")
    void differentDeliveries() throws Exception {
        InvoiceRef invoice = openInvoice();
        String paymentId = pendingPayment(invoice);

        List<ApiReply> replies = inParallel(THREADS,
                index -> deliver(WebhookSigner.succeeded("evt-" + UUID.randomUUID(), paymentId)));

        assertEquals(Map.of("APPLIED", 1L, "ALREADY_FINAL", 9L), outcomes(replies));
        assertSettledOnce(invoice, paymentId);
    }

    @Test
    @DisplayName("AC-19: a delivery and a reconciliation at the same time settle the payment once")
    void deliveryAndReconciliation() throws Exception {
        InvoiceRef invoice = openInvoice();
        String paymentId = pendingPayment(invoice);
        STUB.script(CHARGE_LOOKUP, Reply.of(200, chargeBody("ch_7", "SUCCEEDED", null)));
        clock.set(T0.plus(Duration.ofMinutes(15)));
        String body = WebhookSigner.succeeded("evt-" + UUID.randomUUID(), paymentId);
        String header = WebhookSigner.header("local-dev-secret", WebhookSigner.T0_SECONDS + 900, body);

        List<ApiReply> replies = inParallel(2,
                index -> index == 0 ? deliver(header, body) : post("/api/payments/reconcile", ""));

        replies.forEach(reply -> assertEquals(200, reply.status(), reply.json().toString()));
        assertThat(replies.get(0).text("outcome")).isIn("APPLIED", "ALREADY_FINAL");
        assertSettledOnce(invoice, paymentId);
    }

    @Tag("risk-replay")
    @Tag("risk-money")
    @Test
    @DisplayName("AC-28: ten parallel refunds of 20.00 give six 201 and four 422; refunds never exceed the payment")
    void parallelRefunds() throws Exception {
        String paymentId = pay(openInvoice(), "pay-1").text("id");
        STUB.script(REFUND, Reply.of(201, refundBody("re_1", "SUCCEEDED")).delayed(Duration.ofMillis(100)));
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicReference<BigDecimal> maximum = new AtomicReference<>(BigDecimal.ZERO);
        CompletableFuture<Void> watcher = CompletableFuture.runAsync(() -> watchRefunds(paymentId, running, maximum));

        List<ApiReply> replies = inParallel(THREADS, index -> refund(paymentId, "ref-" + index, "20.00"));
        running.set(false);
        watcher.get(5, TimeUnit.SECONDS);

        assertEquals(Map.of(201, 6L, 422, 4L), statuses(replies));
        replies.stream().filter(reply -> reply.status() == 422)
                .forEach(reply -> assertEquals("REFUND_EXCEEDS_PAYMENT", reply.text("error")));
        ApiReply payment = get("/api/payments/" + paymentId);
        assertEquals("120.00", payment.text("refundedAmount"));
        assertEquals("PARTIALLY_REFUNDED", payment.text("status"));
        assertEquals(new BigDecimal("120.00"), refundSum(paymentId, "'SUCCEEDED'"));
        assertThat(maximum.get()).isLessThanOrEqualTo(new BigDecimal("120.50"));

        String secondPayment = pay(openInvoice(), "pay-1").text("id");
        int calls = STUB.requests(REFUND).size();
        List<ApiReply> same = inParallel(THREADS, index -> refund(secondPayment, "ref-x", "20.00"));
        assertEquals(Map.of(201, 1L, 200, 9L), statuses(same));
        same.stream().filter(reply -> reply.status() == 200)
                .forEach(reply -> assertTrue(reply.json().get("replayed").asBoolean()));
        assertEquals(calls + 1, STUB.requests(REFUND).size());
        assertEquals(1, jdbc.sql("SELECT COUNT(*) FROM refunds WHERE payment_id = :id").param("id", secondPayment)
                .query(Integer.class).single());
    }

    @Tag("risk-replay")
    @Tag("risk-state")
    @Test
    @DisplayName("AC-29: parallel payments of one invoice make one payment and one gateway call")
    void parallelPayments() throws Exception {
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)).delayed(Duration.ofMillis(200)));
        InvoiceRef invoice = openInvoice();

        List<ApiReply> different = inParallel(THREADS, index -> pay(invoice, "pay-" + index));

        assertEquals(1L, statuses(different).get(201));
        different.stream().filter(reply -> reply.status() != 201)
                .forEach(reply -> assertThat(reply.text("error")).isIn("PAYMENT_IN_PROGRESS", "INVOICE_NOT_OPEN"));
        assertEquals(1, payments(invoice));
        assertEquals(1, STUB.requests(CHARGE).size());
        assertEquals(1, outboxCount(invoice.id(), "INVOICE_PAID"));

        InvoiceRef second = openInvoice();
        List<ApiReply> same = inParallel(THREADS, index -> pay(second, "pay-1"));
        assertEquals(Map.of(201, 1L, 200, 9L), statuses(same));
        same.stream().filter(reply -> reply.status() == 200)
                .forEach(reply -> assertTrue(reply.json().get("replayed").asBoolean()));
        assertEquals(1, payments(second));
        assertEquals(2, STUB.requests(CHARGE).size());
    }

    @Tag("risk-state")
    @Tag("risk-contract")
    @Test
    @DisplayName("AC-29: a payment racing manual pay or void: exactly one of them wins, twenty times each")
    void paymentRacesManualOperations() throws Exception {
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)).delayed(Duration.ofMillis(200)));
        for (String manual : List.of("pay", "void")) {
            for (int round = 0; round < 20; round++) {
                InvoiceRef invoice = openInvoice();
                int calls = STUB.requests(CHARGE).size();
                List<ApiReply> replies = inParallel(2, index -> index == 0
                        ? pay(invoice, "pay-1")
                        : post("/api/invoices/" + invoice.id() + "/" + manual, ""));
                assertOneWinner(replies.get(0), replies.get(1), STUB.requests(CHARGE).size() - calls);
                assertThat(outboxCount(invoice.id(), "INVOICE_PAID")).isLessThanOrEqualTo(1);
            }
        }
    }

    @Tag("risk-infra-errors")
    @Test
    @DisplayName("AC-42: an invoice row locked longer than the lock timeout answers 409 CONCURRENT_MODIFICATION in about 2 s")
    void lockTimeoutIsConflict() throws Exception {
        InvoiceRef invoice = openInvoice();
        CountDownLatch locked = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    jdbc.sql("SELECT id FROM invoices WHERE id = :id FOR UPDATE").param("id", invoice.id())
                            .query(String.class).single();
                    locked.countDown();
                    sleep(Duration.ofSeconds(3));
                }));
        assertTrue(locked.await(5, TimeUnit.SECONDS));

        long started = System.nanoTime();
        ApiReply reply = pay(invoice, "pay-1");
        Duration waited = Duration.ofNanos(System.nanoTime() - started);
        holder.get(10, TimeUnit.SECONDS);

        assertRefusal(reply, 409, "CONCURRENT_MODIFICATION", "transaction");
        assertThat(waited).isBetween(Duration.ofMillis(1500), Duration.ofMillis(2900));
        assertEquals(0, payments(invoice));
        assertEquals(0, STUB.requests(CHARGE).size());
    }

    private void assertOneWinner(ApiReply payment, ApiReply manual, int gatewayCalls) {
        if (payment.status() == 201) {
            assertThat(manual.status()).isIn(409, 422);
            assertEquals(1, gatewayCalls);
        } else {
            assertEquals(200, manual.status(), manual.json().toString());
            assertRefusal(payment, 422, "INVOICE_NOT_OPEN", manual.text("status"));
            assertEquals(0, gatewayCalls);
        }
    }

    private void assertSettledOnce(InvoiceRef invoice, String paymentId) {
        assertEquals("SUCCEEDED", get("/api/payments/" + paymentId).text("status"));
        assertEquals("PAID", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(1, outboxCount(invoice.id(), "INVOICE_PAID"));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));
        assertEquals(List.of("INVOICE_ISSUED", "INVOICE_PAID"), auditTypes("INVOICE", invoice.id()));
    }

    private String pendingPayment(InvoiceRef invoice) {
        STUB.script(CHARGE, Reply.of(503, ""));
        String id = pay(invoice, "pay-1").text("id");
        STUB.reset();
        return id;
    }

    private int payments(InvoiceRef invoice) {
        return jdbc.sql("SELECT COUNT(*) FROM payments WHERE invoice_id = :id").param("id", invoice.id())
                .query(Integer.class).single();
    }

    private BigDecimal refundSum(String paymentId, String statuses) {
        return jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM refunds WHERE payment_id = :id AND status IN ("
                + statuses + ")").param("id", paymentId).query(BigDecimal.class).single();
    }

    private void watchRefunds(String paymentId, AtomicBoolean running, AtomicReference<BigDecimal> maximum) {
        while (running.get()) {
            BigDecimal sum = refundSum(paymentId, "'SUCCEEDED', 'PENDING'");
            maximum.accumulateAndGet(sum, BigDecimal::max);
            sleep(Duration.ofMillis(5));
        }
    }

    private static Map<String, Long> outcomes(List<ApiReply> replies) {
        replies.forEach(reply -> assertEquals(200, reply.status(), reply.json().toString()));
        return replies.stream().collect(Collectors.groupingBy(reply -> reply.text("outcome"), Collectors.counting()));
    }

    private static Map<Integer, Long> statuses(List<ApiReply> replies) {
        replies.forEach(reply -> assertThat(reply.status()).isLessThan(500));
        return replies.stream().collect(Collectors.groupingBy(ApiReply::status, Collectors.counting()));
    }

    private static List<ApiReply> inParallel(int count, Function<Integer, ApiReply> request) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<ApiReply>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int index = i;
                Callable<ApiReply> call = () -> {
                    start.await();
                    return request.apply(index);
                };
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<ApiReply> replies = new ArrayList<>();
            for (Future<ApiReply> future : futures) {
                replies.add(future.get(30, TimeUnit.SECONDS));
            }
            return replies;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
