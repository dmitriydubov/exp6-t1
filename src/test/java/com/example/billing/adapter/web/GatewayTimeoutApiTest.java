package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGE;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.web.PaymentRetryApiTest.assertSameCalls;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.example.billing.adapter.gateway.GatewayStub.Reply;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@ShortTimeoutPaymentApiTest
@Tag("risk-infra-errors")
class GatewayTimeoutApiTest extends StubbedPaymentApiSupport {

    private static final String SUCCEEDED = chargeBody("ch_1", "SUCCEEDED", null);

    @Test
    @DisplayName("AC-6: a first answer slower than read-timeout is retried; the second call succeeds with the same key and body")
    void retriesAfterReadTimeout() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(201, SUCCEEDED).delayed(Duration.ofSeconds(1)), Reply.of(201, SUCCEEDED));

        ApiReply reply = pay(invoice, "pay-1");

        assertEquals(201, reply.status());
        assertEquals("SUCCEEDED", reply.text("status"));
        assertEquals("2", reply.text("attempts"));
        assertSameCalls(STUB.requests(CHARGE), 2, reply.text("id"));
    }

    @Test
    @DisplayName("AC-7: a gateway always slower than read-timeout gets three calls; the payment stays PENDING")
    void exhaustsRetriesOnTimeouts() {
        InvoiceRef invoice = openInvoice();
        STUB.script(CHARGE, Reply.of(201, SUCCEEDED).delayed(Duration.ofSeconds(1)));

        ApiReply reply = pay(invoice, "pay-1");

        assertEquals(202, reply.status());
        assertEquals("PENDING", reply.text("status"));
        assertNull(reply.text("chargeId"));
        assertEquals("3", reply.text("attempts"));
        assertEquals(3, STUB.requests(CHARGE).size());
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
    }
}
