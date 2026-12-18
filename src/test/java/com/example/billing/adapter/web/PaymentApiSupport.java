package com.example.billing.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.application.WebhookSigner;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * HTTP and SQL helpers of the payment integration tests: requests, a fresh {@code OPEN} invoice of 120.50 per test,
 * signed webhook deliveries, outbox and audit reads.
 */
public abstract class PaymentApiSupport {

    protected static final Instant T0 = PaymentTestConfiguration.T0;
    protected static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    protected int port;

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected GatewayTransactionProbe transactionProbe;

    /** A response with its parsed JSON body. */
    public record ApiReply(int status, JsonNode json) {

        public String text(String field) {
            JsonNode value = json.get(field);
            return value == null || value.isNull() ? null : value.asString();
        }
    }

    /** The start invoice S of a new organisation A with a {@code PAY_M} x 2 subscription. */
    public record InvoiceRef(String id, String accountId, String subscriptionId) {
    }

    @BeforeEach
    void resetClockAndProbe() {
        clock.set(T0);
        transactionProbe.clear();
    }

    protected ApiReply get(String path) {
        return send(HttpRequest.newBuilder(uri(path)).GET().build());
    }

    protected ApiReply post(String path, String body) {
        return send(HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build());
    }

    protected ApiReply pay(InvoiceRef invoice, String key) {
        return post("/api/invoices/" + invoice.id() + "/payments", "{\"idempotencyKey\":\"" + key + "\"}");
    }

    protected ApiReply refund(String paymentId, String key, String amount) {
        return post("/api/payments/" + paymentId + "/refunds",
                "{\"idempotencyKey\":\"" + key + "\",\"amount\":\"" + amount + "\"}");
    }

    protected ApiReply deliver(String signature, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri("/api/payment-gateway/webhooks"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (signature != null) {
            request.header("Gateway-Signature", signature);
        }
        return send(request.build());
    }

    protected ApiReply deliver(String body) {
        return deliver(WebhookSigner.header(body), body);
    }

    protected InvoiceRef openInvoice() {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        ApiReply plan = post("/api/plans", "{\"code\":\"PAY_M_" + suffix + "\",\"name\":\"Pay monthly\","
                + "\"tier\":\"GROWTH\",\"cycle\":\"MONTHLY\",\"basePrice\":\"60.25\",\"includedUnits\":100,"
                + "\"overageUnitPrice\":\"0.10\"}");
        assertEquals(201, plan.status());
        String accountId = post("/api/accounts", "{\"externalRef\":\"org-" + suffix + "\",\"name\":\"Org A\"}")
                .text("id");
        ApiReply subscription = post("/api/subscriptions", "{\"accountId\":\"" + accountId + "\",\"planCode\":\"PAY_M_"
                + suffix + "\",\"seats\":2,\"startDate\":\"2027-03-01\"}");
        JsonNode invoice = subscription.json().get("initialInvoice");
        assertEquals("120.50", invoice.get("total").asString());
        return new InvoiceRef(invoice.get("id").asString(), accountId,
                subscription.json().get("subscription").get("id").asString());
    }

    protected int outboxCount(String aggregateId, String eventType) {
        return jdbc.sql("SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = :id AND event_type = :type")
                .param("id", aggregateId).param("type", eventType).query(Integer.class).single();
    }

    protected List<String> auditTypes(String entityType, String entityId) {
        return jdbc.sql("SELECT event_type FROM audit_events WHERE entity_type = :type AND entity_id = :id ORDER BY seq")
                .param("type", entityType).param("id", entityId).query(String.class).list();
    }

    protected JsonNode outboxPayload(String aggregateId, String eventType) {
        String payload = jdbc.sql("SELECT payload FROM outbox_events WHERE aggregate_id = :id AND event_type = :type")
                .param("id", aggregateId).param("type", eventType).query(String.class).single();
        return JSON.readTree(payload);
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static ApiReply send(HttpRequest request) {
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            String body = response.body();
            return new ApiReply(response.statusCode(), body.isEmpty() ? JSON.nullNode() : JSON.readTree(body));
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
