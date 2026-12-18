package com.example.billing.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Tag("no-mutate")
@Tag("risk-infra-errors")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        PaymentApiProperties.DATABASE + "payments-closed" + PaymentApiProperties.DATABASE_OPTIONS,
        PaymentApiProperties.FAST_BACKOFF,
        PaymentApiProperties.NO_BACKGROUND_RECONCILE
})
@Import(PaymentTestConfiguration.class)
class ClosedPortApiTest extends PaymentApiSupport {

    @DynamicPropertySource
    static void closedGateway(DynamicPropertyRegistry registry) {
        int port = freePort();
        registry.add("billing.gateway.base-url", () -> "http://127.0.0.1:" + port);
    }

    @Test
    @DisplayName("AC-7: a gateway on a closed port gets three attempts; the payment stays PENDING and the invoice OPEN")
    void closedPortLeavesPaymentPending() {
        InvoiceRef invoice = openInvoice();

        ApiReply reply = pay(invoice, "pay-1");

        assertEquals(202, reply.status());
        assertEquals("PENDING", reply.text("status"));
        assertNull(reply.text("chargeId"));
        assertNull(reply.text("failureReason"));
        assertEquals("3", reply.text("attempts"));
        assertEquals(3, transactionProbe.observations().size());
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, outboxCount(invoice.id(), "INVOICE_PAID"));
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
