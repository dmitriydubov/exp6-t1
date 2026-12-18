package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.SECRET;
import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class WebhookSignatureTest {

    static final String VECTOR_BODY = "{\"eventId\":\"evt_1\",\"type\":\"charge.succeeded\",\"chargeId\":\"ch_1\","
            + "\"merchantReference\":\"pay-1\",\"occurredAt\":\"2027-03-10T11:59:00Z\",\"declineCode\":null}";
    static final String VECTOR_V1 = "d453ef16060432e0a868a51533d1470ffe5ead7d75d6c9288fefd477a508e01e";
    private static final String HEX = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private final BillingTestFixture clockHolder = new BillingTestFixture();
    private final WebhookSignature signature =
            new WebhookSignature(new WebhookSettings(SECRET, Duration.ofMinutes(5)), clockHolder.clock);

    @Test
    @DisplayName("AC-15: the signature vector of the card is accepted, one changed digit of v1 is not")
    void signatureVector() {
        byte[] body = VECTOR_BODY.getBytes(StandardCharsets.UTF_8);

        assertEquals(146, body.length);
        assertEquals(VECTOR_V1, WebhookSigner.signature(SECRET, T0_SECONDS, VECTOR_BODY));
        assertDoesNotThrow(() -> signature.verify("t=1804680000,v1=" + VECTOR_V1, body));
        assertRefused("INVALID_SIGNATURE", "v1",
                "t=1804680000,v1=" + VECTOR_V1.replaceFirst("d453", "d454"), VECTOR_BODY);
    }

    @ParameterizedTest(name = "header [{0}]")
    @NullSource
    @ValueSource(strings = {"", "garbage", "t=abc,v1=" + HEX, "v1=" + HEX + ",t=1804680000", "t=1804680000",
            "t=1804680000,v1=", "t=1804680000, v1=" + HEX, "t=1804680000,v1=" + HEX + ",v0=1",
            "t=1234567890123456789,v1=" + HEX})
    @DisplayName("AC-14: a missing header or one not in the format t=<t>,v1=<v1> is INVALID_SIGNATURE Gateway-Signature")
    void malformedHeader(String header) {
        assertRefused("INVALID_SIGNATURE", "Gateway-Signature", header, VECTOR_BODY);
    }

    @Tag("risk-time")
    @ParameterizedTest(name = "t = {0}")
    @ValueSource(longs = {1_804_679_699L, 1_804_680_301L, 999_999_999_999_999_999L})
    @DisplayName("AC-14: t outside the five-minute window is STALE_SIGNATURE t, even with a valid signature")
    void staleTimestamp(long timestamp) {
        assertRefused("STALE_SIGNATURE", "t", WebhookSigner.header(SECRET, timestamp, VECTOR_BODY), VECTOR_BODY);
        assertRefused("STALE_SIGNATURE", "t", "t=" + timestamp + ",v1=" + HEX, VECTOR_BODY);
    }

    @Tag("risk-time")
    @ParameterizedTest(name = "t = {0}")
    @ValueSource(longs = {1_804_679_700L, 1_804_680_300L})
    @DisplayName("AC-14: t exactly five minutes from the clock with a valid signature is accepted")
    void windowBoundary(long timestamp) {
        assertDoesNotThrow(() -> signature.verify(WebhookSigner.header(SECRET, timestamp, VECTOR_BODY),
                VECTOR_BODY.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    @DisplayName("AC-14: another secret, a body changed after signing and an upper-case v1 are INVALID_SIGNATURE v1")
    void signatureMismatch() {
        assertRefused("INVALID_SIGNATURE", "v1", WebhookSigner.header("other-secret", T0_SECONDS, VECTOR_BODY),
                VECTOR_BODY);
        assertRefused("INVALID_SIGNATURE", "v1", "t=1804680000,v1=" + VECTOR_V1, VECTOR_BODY.replace("evt_1", "evt_2"));
        assertRefused("INVALID_SIGNATURE", "v1", "t=1804680000,v1=" + VECTOR_V1.toUpperCase(Locale.ROOT), VECTOR_BODY);
    }

    @Tag("risk-input-cost")
    @Test
    @DisplayName("AC-14: a 4000-character header is refused in less than a second")
    void longHeaderIsCheap() {
        String header = "t=1804680000,v1=" + "f".repeat(3984);

        assertEquals(4000, header.length());
        assertTimeoutPreemptively(Duration.ofSeconds(1),
                () -> assertRefused("INVALID_SIGNATURE", "Gateway-Signature", header, VECTOR_BODY));
    }

    @Test
    @DisplayName("AC-41: settings and refusals never show the secret or the signature")
    void secretStaysHidden() {
        WebhookSettings settings = new WebhookSettings(SECRET, Duration.ofMinutes(5));
        BillingException refusal = assertThrows(BillingException.class,
                () -> signature.verify("t=1804680000,v1=" + VECTOR_V1, "{}".getBytes(StandardCharsets.UTF_8)));

        assertFalse(settings.toString().contains(SECRET));
        assertEquals("WebhookSettings[tolerance=PT5M]", settings.toString());
        assertFalse(refusal.getMessage().contains(VECTOR_V1));
        assertEquals("INVALID_SIGNATURE: v1", refusal.getMessage());
    }

    private void assertRefused(String code, String detail, String header, String body) {
        BillingException refusal = assertThrows(BillingException.class,
                () -> signature.verify(header, body.getBytes(StandardCharsets.UTF_8)));
        assertEquals(BillingException.Kind.UNAUTHORIZED, refusal.kind());
        assertEquals(code, refusal.code());
        assertEquals(detail, refusal.detail());
    }
}
