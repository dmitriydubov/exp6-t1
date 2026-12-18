package com.example.billing.adapter.gateway;

import com.example.billing.application.ChargeAnswer;
import com.example.billing.application.ChargeRequest;
import com.example.billing.application.GatewayRefundRequest;
import com.example.billing.application.GatewayResponse;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.RefundAnswer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Payment gateway over HTTP and JSON: one request per call; timeouts, refused and broken connections are transient.
 */
public class RestClientPaymentGateway implements PaymentGateway {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final String MERCHANT_REFERENCE = "merchantReference";
    private static final String CHARGES = "/v1/charges";
    private static final String REFUNDS = "/v1/refunds";

    private final RestClient client;
    private final JsonMapper json;
    private final GatewayAnswerReader answers;
    private final String currency;

    public RestClientPaymentGateway(RestClient client, JsonMapper json, String currency) {
        this.client = client;
        this.json = json;
        this.answers = new GatewayAnswerReader(json);
        this.currency = currency;
    }

    @Override
    public GatewayResponse<ChargeAnswer> charge(ChargeRequest request) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put(MERCHANT_REFERENCE, request.paymentId());
        body.put("amount", request.amount().toString());
        body.put("currency", currency);
        body.put("description", "Invoice " + request.invoiceId());
        return send(() -> client.post().uri(CHARGES)
                .header(IDEMPOTENCY_KEY, request.paymentId())
                .contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsBytes(body))
                .exchange((httpRequest, response) -> GatewayResponseClassifier.created(response, answers::charge)));
    }

    @Override
    public GatewayResponse<ChargeAnswer> findCharge(String paymentId) {
        return send(() -> client.get()
                .uri(uri -> uri.path(CHARGES).queryParam(MERCHANT_REFERENCE, paymentId).build())
                .exchange((httpRequest, response) -> GatewayResponseClassifier.lookup(response, answers::charge)));
    }

    @Override
    public GatewayResponse<RefundAnswer> refund(GatewayRefundRequest request) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("chargeId", request.chargeId());
        body.put(MERCHANT_REFERENCE, request.refundId());
        body.put("amount", request.amount().toString());
        return send(() -> client.post().uri(REFUNDS)
                .header(IDEMPOTENCY_KEY, request.refundId())
                .contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsBytes(body))
                .exchange((httpRequest, response) -> GatewayResponseClassifier.created(response, answers::refund)));
    }

    @Override
    public GatewayResponse<RefundAnswer> findRefund(String refundId) {
        return send(() -> client.get()
                .uri(uri -> uri.path(REFUNDS).queryParam(MERCHANT_REFERENCE, refundId).build())
                .exchange((httpRequest, response) -> GatewayResponseClassifier.lookup(response, answers::refund)));
    }

    private static <T> GatewayResponse<T> send(Supplier<GatewayResponse<T>> exchange) {
        try {
            return exchange.get();
        } catch (ResourceAccessException unreachable) {
            return GatewayResponse.unavailable();
        }
    }
}
