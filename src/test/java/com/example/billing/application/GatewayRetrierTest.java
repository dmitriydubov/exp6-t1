package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("risk-time")
class GatewayRetrierTest {

    private final RecordingPause pause = new RecordingPause();

    @Test
    @DisplayName("AC-8: default policy pauses 0.2 s and 0.4 s between three transient calls without moving the clock")
    void defaultBackoff() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.unavailable());

        Payment pending = fx.pay(invoice, "pay-1");

        assertEquals(List.of(Duration.ofMillis(200), Duration.ofMillis(400)), fx.pause.durations);
        assertEquals(3, pending.attempts());
        assertEquals(T0, fx.billing.clock.instant());
    }

    @Test
    @DisplayName("AC-8: max-attempts 5 and initial-backoff 0.1 s pause 0.1, 0.2, 0.4 and 0.8 s")
    void exponentialBackoff() {
        GatewayRetrier retrier = new GatewayRetrier(new RetryPolicy(5, Duration.ofMillis(100)), pause);

        GatewayCallResult<String> result = retrier.call(GatewayResponse::unavailable);

        assertEquals(List.of(Duration.ofMillis(100), Duration.ofMillis(200), Duration.ofMillis(400),
                Duration.ofMillis(800)), pause.durations);
        assertEquals(5, result.attempts());
        assertTrue(result.response().isTransient());
    }

    @Test
    @DisplayName("AC-8: an answer after a transient failure ends the calls and the pauses")
    void answerStopsRetries() {
        Deque<GatewayResponse<String>> script = new ArrayDeque<>(List.of(GatewayResponse.unavailable(),
                GatewayResponse.answered("done"), GatewayResponse.unavailable()));
        GatewayRetrier retrier = new GatewayRetrier(new RetryPolicy(5, Duration.ofMillis(100)), pause);

        GatewayCallResult<String> result = retrier.call(script::poll);

        assertEquals(new GatewayCallResult<>(GatewayResponse.answered("done"), 2), result);
        assertEquals(List.of(Duration.ofMillis(100)), pause.durations);
        assertEquals(1, script.size());
    }

    @ParameterizedTest(name = "gateway {0}")
    @ValueSource(ints = {400, 409, 422})
    @DisplayName("AC-8: a rejection 400, 409 or 422 is final: no pause and no other call")
    void rejectionIsFinal(int httpStatus) {
        GatewayRetrier retrier = new GatewayRetrier(new RetryPolicy(3, Duration.ofMillis(200)), pause);

        GatewayCallResult<String> result = retrier.call(() -> GatewayResponse.rejected(httpStatus));

        assertEquals(new GatewayCallResult<>(GatewayResponse.rejected(httpStatus), 1), result);
        assertTrue(pause.durations.isEmpty());
        assertFalse(result.response().isTransient());
    }

    @Test
    @DisplayName("AC-8: an interrupted pause stops the retries and leaves the outcome unknown")
    void interruptedPauseStopsRetries() {
        pause.interruptAfter(1);
        GatewayRetrier retrier = new GatewayRetrier(new RetryPolicy(5, Duration.ofMillis(100)), pause);

        GatewayCallResult<String> result = retrier.call(GatewayResponse::unavailable);

        assertEquals(2, result.attempts());
        assertEquals(List.of(Duration.ofMillis(100), Duration.ofMillis(200)), pause.durations);
        assertTrue(result.response().isTransient());
    }

    @Test
    @DisplayName("AC-8: an interrupted pause leaves the payment PENDING with the calls made")
    void interruptedPauseKeepsPaymentPending() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.pause.interruptAfter(0);
        Invoice invoice = fx.openInvoice();
        fx.gateway.scriptCharges(GatewayResponse.unavailable());

        Payment pending = fx.pay(invoice, "pay-1");

        assertEquals(PaymentStatus.PENDING, pending.status());
        assertEquals(1, pending.attempts());
        assertEquals(1, fx.gateway.chargeRequests.size());
    }
}
