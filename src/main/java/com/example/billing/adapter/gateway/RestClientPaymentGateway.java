package com.example.billing.adapter.gateway;

import com.example.billing.application.ChargeAnswer;
import com.example.billing.application.ChargeRequest;
import com.example.billing.application.GatewayRefundRequest;
import com.example.billing.application.GatewayResponse;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.RefundAnswer;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Payment gateway over HTTP and JSON: one request per call; timeouts, refused and broken connections are transient.
 */
public class RestClientPaymentGateway implements PaymentGateway {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final String MERCHANT_REFERENCE = "merchantReference";
    private static final String AMOUNT = "amount";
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
        ObjectNode body = json.createObjectNode()
                .put(MERCHANT_REFERENCE, request.paymentId())
                .put(AMOUNT, request.amount().toString())
                .put("currency", currency)
                .put("description", "Invoice " + request.invoiceId());
        return create(CHARGES, request.paymentId(), body, answers::charge);
    }

    @Override
    public GatewayResponse<ChargeAnswer> findCharge(String paymentId) {
        return lookup(CHARGES, paymentId, answers::charge);
    }

    @Override
    public GatewayResponse<RefundAnswer> refund(GatewayRefundRequest request) {
        ObjectNode body = json.createObjectNode()
                .put("chargeId", request.chargeId())
                .put(MERCHANT_REFERENCE, request.refundId())
                .put(AMOUNT, request.amount().toString());
        return create(REFUNDS, request.refundId(), body, answers::refund);
    }

    @Override
    public GatewayResponse<RefundAnswer> findRefund(String refundId) {
        return lookup(REFUNDS, refundId, answers::refund);
    }

    private <T> GatewayResponse<T> create(String path, String reference, ObjectNode body,
            Function<byte[], Optional<T>> reader) {
        return send(() -> client.post().uri(path)
                .header(IDEMPOTENCY_KEY, reference)
                .contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsBytes(body))
                .exchange((httpRequest, response) -> GatewayResponseClassifier.created(response, reader)));
    }

    private <T> GatewayResponse<T> lookup(String path, String reference, Function<byte[], Optional<T>> reader) {
        return send(() -> client.get()
                .uri(uri -> uri.path(path).queryParam(MERCHANT_REFERENCE, reference).build())
                .exchange((httpRequest, response) -> GatewayResponseClassifier.lookup(response, reader)));
    }

    private static <T> GatewayResponse<T> send(Supplier<GatewayResponse<T>> exchange) {
        try {
            return exchange.get();
        } catch (ResourceAccessException unreachable) {
            return GatewayResponse.unavailable();
        }
    }
}
