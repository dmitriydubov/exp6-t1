package com.example.billing.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;

@PaymentApiTest
class SchemaAndContractApiTest extends StubbedPaymentApiSupport {

    private static final String BASELINE_SHA256 = "3290521059f56dc874ea0d44d85027f6cd0d943bbb8fc932dd24be8bad0145e7";

    @Value("${spring.sql.init.mode}")
    private String sqlInitMode;

    @Test
    @DisplayName("AC-32: Flyway applied versions 1 and 2; schema.sql is gone and V1 is the former schema byte for byte")
    void flywayMigrations() throws IOException, NoSuchAlgorithmException {
        List<String> history = jdbc.sql("SELECT version, success FROM flyway_schema_history "
                        + "WHERE version IS NOT NULL ORDER BY installed_rank")
                .query((rs, row) -> rs.getString(1) + ":" + rs.getBoolean(2)).list();

        assertEquals(List.of("1:true", "2:true"), history);
        assertFalse(new ClassPathResource("schema.sql").exists());
        assertEquals(BASELINE_SHA256, sha256(new ClassPathResource("db/migration/V1__baseline.sql")));
        assertTrue(new ClassPathResource("db/migration/V2__payments.sql").exists());
        assertEquals("never", sqlInitMode);
    }

    @Test
    @DisplayName("AC-33: application.properties holds the ten gateway and payment settings, the outbox period and the secret variable")
    void defaultSettings() throws IOException {
        String properties;
        try (InputStream in = new ClassPathResource("application.properties").getInputStream()) {
            properties = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        List<String> lines = properties.lines().toList();
        assertTrue(lines.containsAll(List.of(
                "billing.gateway.base-url=http://localhost:8099",
                "billing.gateway.connect-timeout=PT1S",
                "billing.gateway.read-timeout=PT2S",
                "billing.gateway.max-attempts=3",
                "billing.gateway.initial-backoff=PT0.2S",
                "billing.gateway.currency=USD",
                "billing.gateway.webhook-secret=${BILLING_GATEWAY_WEBHOOK_SECRET:local-dev-secret}",
                "billing.gateway.signature-tolerance=PT5M",
                "billing.payments.stuck-after=PT15M",
                "billing.payments.reconcile-interval=PT1M",
                "billing.outbox.publish-interval=PT1S",
                "spring.sql.init.mode=never")), properties);
    }

    @Tag("risk-contract")
    @Test
    @DisplayName("AC-34: invoices without payments keep their paths, fields, codes and refusal order")
    void formerEndpointsKeepContract() {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        InvoiceRef invoice = openInvoice();
        ApiReply paid = post("/api/invoices/" + invoice.id() + "/pay", "");
        ApiReply repeated = post("/api/invoices/" + invoice.id() + "/pay", "");
        ApiReply voidPaid = post("/api/invoices/" + invoice.id() + "/void", "");

        assertEquals(200, paid.status());
        assertEquals(Set.of("id", "subscriptionId", "accountId", "kind", "periodStart", "periodEnd", "lines",
                "subtotal", "total", "status", "issuedAt", "paidAt"), keys(paid.json()));
        assertEquals(List.of(422, 422), List.of(repeated.status(), voidPaid.status()));
        assertEquals("INVOICE_NOT_OPEN", repeated.text("error"));
        assertEquals("PAID", voidPaid.text("detail"));
        assertEquals(404, post("/api/invoices/unknown-" + suffix + "/pay", "").status());
        assertEquals("invoiceId", post("/api/invoices/bad%20id/void", "").text("detail"));
        assertEquals(400, post("/api/plans", "{broken").status());
        assertEquals(List.of("INVOICE_ISSUED", "INVOICE_PAID"), auditTypes("INVOICE", invoice.id()));
        assertEquals(0, jdbc.sql("SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = :id")
                .param("id", invoice.id()).query(Integer.class).single());
    }

    private static String sha256(ClassPathResource resource) throws IOException, NoSuchAlgorithmException {
        try (InputStream in = resource.getInputStream()) {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes()));
        }
    }

    private static Set<String> keys(JsonNode node) {
        Set<String> keys = new TreeSet<>();
        node.properties().forEach(entry -> keys.add(entry.getKey()));
        return keys;
    }
}
