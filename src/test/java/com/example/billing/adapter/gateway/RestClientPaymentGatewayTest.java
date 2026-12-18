package com.example.billing.adapter.gateway;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND_LOOKUP;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.adapter.gateway.GatewayStub.Recorded;
import com.example.billing.adapter.gateway.GatewayStub.Reply;
import com.example.billing.application.ChargeAnswer;
import com.example.billing.application.ChargeRequest;
import com.example.billing.application.GatewayChargeStatus;
import com.example.billing.application.GatewayRefundRequest;
import com.example.billing.application.GatewayRefundStatus;
import com.example.billing.application.GatewayResponse;
import com.example.billing.application.RefundAnswer;
import com.example.billing.domain.Money;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Tag("risk-infra-errors")
class RestClientPaymentGatewayTest {

    private static final GatewayStub STUB = GatewayStub.start();
    private static final ChargeRequest CHARGE_REQUEST = new ChargeRequest("pay-id-1", "inv-1", Money.parse("120.50"));
    private static final GatewayRefundRequest REFUND_REQUEST =
            new GatewayRefundRequest("ref-id-1", "ch_1", Money.parse("30"));

    private final RestClientPaymentGateway gateway = gateway(STUB.baseUrl(), "USD");

    @BeforeEach
    void resetStub() {
        STUB.reset();
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @Test
    @DisplayName("AC-2: the charge body carries the configured currency")
    void chargeUsesConfiguredCurrency() {
        gateway(STUB.baseUrl(), "EUR").charge(CHARGE_REQUEST);

        assertEquals("{\"merchantReference\":\"pay-id-1\",\"amount\":\"120.50\",\"currency\":\"EUR\","
                + "\"description\":\"Invoice inv-1\"}", STUB.requests(CHARGE).get(0).body());
    }

    @Test
    @DisplayName("AC-38: a charge is POST /v1/charges with JSON, the payment id as idempotency key and the merchant reference")
    void chargeRequestShape() {
        GatewayResponse<ChargeAnswer> response = gateway.charge(CHARGE_REQUEST);

        Recorded request = STUB.requests(CHARGE).get(0);
        assertEquals("application/json", request.contentType());
        assertEquals("pay-id-1", request.idempotencyKey());
        assertEquals("{\"merchantReference\":\"pay-id-1\",\"amount\":\"120.50\",\"currency\":\"USD\","
                + "\"description\":\"Invoice inv-1\"}", request.body());
        assertEquals(GatewayResponse.answered(new ChargeAnswer("ch_1", GatewayChargeStatus.SUCCEEDED,
                Optional.empty())), response);
    }

    @Test
    @DisplayName("AC-38: 201 PENDING and 201 DECLINED with a decline code are answers")
    void chargeAnswers() {
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_2", "PENDING", null)),
                Reply.of(201, chargeBody("ch_3", "DECLINED", "insufficient_funds")),
                Reply.of(201, "{\"chargeId\":\"ch_4\",\"status\":\"DECLINED\",\"declineCode\":\"\",\"extra\":1}"));

        assertEquals(GatewayResponse.answered(new ChargeAnswer("ch_2", GatewayChargeStatus.PENDING,
                Optional.empty())), gateway.charge(CHARGE_REQUEST));
        assertEquals(GatewayResponse.answered(new ChargeAnswer("ch_3", GatewayChargeStatus.DECLINED,
                Optional.of("insufficient_funds"))), gateway.charge(CHARGE_REQUEST));
        assertEquals(GatewayResponse.answered(new ChargeAnswer("ch_4", GatewayChargeStatus.DECLINED,
                Optional.of(""))), gateway.charge(CHARGE_REQUEST));
    }

    @ParameterizedTest(name = "HTTP {0}")
    @ValueSource(ints = {400, 409, 422})
    @DisplayName("AC-38: 400, 409 and 422 are rejections")
    void rejections(int status) {
        STUB.script(CHARGE, Reply.of(status, "{\"error\":\"bad\"}"));
        STUB.script(REFUND, Reply.of(status, ""));

        assertEquals(GatewayResponse.rejected(status), gateway.charge(CHARGE_REQUEST));
        assertEquals(GatewayResponse.rejected(status), gateway.refund(REFUND_REQUEST));
    }

    @ParameterizedTest(name = "HTTP {0}")
    @ValueSource(ints = {429, 500, 502, 503, 504, 200, 202, 301, 401, 403, 404})
    @DisplayName("AC-38: 429, 5xx and any other code on POST are transient failures")
    void transientCodes(int status) {
        STUB.script(CHARGE, Reply.of(status, chargeBody("ch_1", "SUCCEEDED", null)));
        STUB.script(REFUND, Reply.of(status, refundBody("re_1", "SUCCEEDED")));

        assertEquals(GatewayResponse.unavailable(), gateway.charge(CHARGE_REQUEST));
        assertEquals(GatewayResponse.unavailable(), gateway.refund(REFUND_REQUEST));
    }

    @Tag("risk-storage")
    @ParameterizedTest(name = "body {0}")
    @ValueSource(strings = {"not json", "[]", "", "{\"chargeId\":\"ch_1\",\"status\":\"REFUNDED\"}",
        "{\"chargeId\":\"\",\"status\":\"SUCCEEDED\"}", "{\"chargeId\":\" \",\"status\":\"SUCCEEDED\"}",
        "{\"status\":\"SUCCEEDED\"}", "{\"chargeId\":7,\"status\":\"SUCCEEDED\"}", "{\"chargeId\":\"ch_1\"}",
        "{\"chargeId\":\"ch_1\",\"status\":\"DECLINED\",\"declineCode\":5}"})
    @DisplayName("AC-38: 201 with an unreadable body, an unknown status or an empty chargeId is a transient failure")
    void unreadableCharge(String body) {
        STUB.script(CHARGE, Reply.of(201, body));

        assertEquals(GatewayResponse.unavailable(), gateway.charge(CHARGE_REQUEST));
    }

    @Tag("risk-storage")
    @Test
    @DisplayName("AC-38: a chargeId or declineCode of 201 characters is a transient failure, 200 characters are accepted")
    void referenceLengthLimit() {
        String longest = "c".repeat(200);
        STUB.script(CHARGE, Reply.of(201, chargeBody("c".repeat(201), "SUCCEEDED", null)),
                Reply.of(201, chargeBody("ch_1", "DECLINED", "d".repeat(201))),
                Reply.of(201, chargeBody(longest, "DECLINED", longest)));

        assertEquals(GatewayResponse.unavailable(), gateway.charge(CHARGE_REQUEST));
        assertEquals(GatewayResponse.unavailable(), gateway.charge(CHARGE_REQUEST));
        assertEquals(GatewayResponse.answered(new ChargeAnswer(longest, GatewayChargeStatus.DECLINED,
                Optional.of(longest))), gateway.charge(CHARGE_REQUEST));
    }

    @Test
    @DisplayName("AC-38: a response slower than read-timeout is a transient failure")
    void readTimeout() {
        STUB.script(CHARGE, Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)).delayed(Duration.ofSeconds(1)));

        long started = System.nanoTime();
        assertEquals(GatewayResponse.unavailable(), gateway.charge(CHARGE_REQUEST));
        assertEquals(true, Duration.ofNanos(System.nanoTime() - started).compareTo(Duration.ofMillis(900)) < 0);
    }

    @Test
    @DisplayName("AC-38: a refused connection is a transient failure of every operation")
    void refusedConnection() throws IOException {
        RestClientPaymentGateway closed = gateway("http://127.0.0.1:" + freePort(), "USD");

        assertEquals(GatewayResponse.unavailable(), closed.charge(CHARGE_REQUEST));
        assertEquals(GatewayResponse.unavailable(), closed.findCharge("pay-id-1"));
        assertEquals(GatewayResponse.unavailable(), closed.refund(REFUND_REQUEST));
        assertEquals(GatewayResponse.unavailable(), closed.findRefund("ref-id-1"));
    }

    @Test
    @DisplayName("AC-38: a charge lookup is GET /v1/charges?merchantReference: 200 answers, 404 is absent, other codes unknown")
    void chargeLookup() {
        STUB.script(CHARGE_LOOKUP, Reply.of(200, chargeBody("ch_7", "SUCCEEDED", null)), Reply.of(404, ""),
                Reply.of(500, ""), Reply.of(200, "broken"), Reply.of(201, chargeBody("ch_7", "SUCCEEDED", null)));

        assertEquals(GatewayResponse.answered(new ChargeAnswer("ch_7", GatewayChargeStatus.SUCCEEDED,
                Optional.empty())), gateway.findCharge("pay-id-1"));
        assertEquals(GatewayResponse.absent(), gateway.findCharge("pay-id-1"));
        assertEquals(GatewayResponse.unavailable(), gateway.findCharge("pay-id-1"));
        assertEquals(GatewayResponse.unavailable(), gateway.findCharge("pay-id-1"));
        assertEquals(GatewayResponse.unavailable(), gateway.findCharge("pay-id-1"));
        assertEquals("merchantReference=pay-id-1", STUB.requests(CHARGE_LOOKUP).get(0).query());
        assertEquals(5, STUB.requests(CHARGE_LOOKUP).size());
    }

    @Test
    @DisplayName("AC-38: a refund is POST /v1/refunds with the refund id as idempotency key; 201 SUCCEEDED and FAILED answer")
    void refundRequestShape() {
        STUB.script(REFUND, Reply.of(201, refundBody("re_1", "SUCCEEDED")), Reply.of(201, refundBody("re_2", "FAILED")),
                Reply.of(201, refundBody("re_3", "PENDING")), Reply.of(201, "{\"status\":\"FAILED\"}"));

        assertEquals(GatewayResponse.answered(new RefundAnswer("re_1", GatewayRefundStatus.SUCCEEDED)),
                gateway.refund(REFUND_REQUEST));
        assertEquals(GatewayResponse.answered(new RefundAnswer("re_2", GatewayRefundStatus.FAILED)),
                gateway.refund(REFUND_REQUEST));
        assertEquals(GatewayResponse.unavailable(), gateway.refund(REFUND_REQUEST));
        assertEquals(GatewayResponse.unavailable(), gateway.refund(REFUND_REQUEST));
        Recorded request = STUB.requests(REFUND).get(0);
        assertEquals("ref-id-1", request.idempotencyKey());
        assertEquals("application/json", request.contentType());
        assertEquals("{\"chargeId\":\"ch_1\",\"merchantReference\":\"ref-id-1\",\"amount\":\"30.00\"}", request.body());
    }

    @Test
    @DisplayName("AC-38: a refund lookup is GET /v1/refunds?merchantReference: 200 answers, 404 is absent")
    void refundLookup() {
        STUB.script(REFUND_LOOKUP, Reply.of(200, refundBody("re_7", "SUCCEEDED")), Reply.of(404, ""),
                Reply.of(503, ""));

        assertEquals(GatewayResponse.answered(new RefundAnswer("re_7", GatewayRefundStatus.SUCCEEDED)),
                gateway.findRefund("ref-id-1"));
        assertEquals(GatewayResponse.absent(), gateway.findRefund("ref-id-1"));
        assertEquals(GatewayResponse.unavailable(), gateway.findRefund("ref-id-1"));
        assertEquals(List.of("merchantReference=ref-id-1"), STUB.requests(REFUND_LOOKUP).stream()
                .map(Recorded::query).distinct().toList());
    }

    static RestClientPaymentGateway gateway(String baseUrl, String currency) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(500))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(300));
        RestClient client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        return new RestClientPaymentGateway(client, JsonMapper.builder().build(), currency);
    }

    static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
