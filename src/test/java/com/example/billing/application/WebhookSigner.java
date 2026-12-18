package com.example.billing.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs webhook bodies the way the payment gateway does: {@code t=<t>,v1=hex(HMAC-SHA256(secret, "<t>." + body))}.
 */
public final class WebhookSigner {

    public static final long T0_SECONDS = 1_804_680_000L;

    private WebhookSigner() {
    }

    public static String header(String secret, long timestamp, String body) {
        return "t=" + timestamp + ",v1=" + signature(secret, timestamp, body);
    }

    public static String header(String body) {
        return header(PaymentTestFixture.SECRET, T0_SECONDS, body);
    }

    public static String signature(String secret, long timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static String event(String eventId, String type, String merchantReference, String declineCode) {
        String code = declineCode == null ? "null" : "\"" + declineCode + "\"";
        return "{\"eventId\":\"" + eventId + "\",\"type\":\"" + type + "\",\"chargeId\":\"ch_9\","
                + "\"merchantReference\":\"" + merchantReference + "\",\"occurredAt\":\"2027-03-10T11:59:00Z\","
                + "\"declineCode\":" + code + "}";
    }

    public static String succeeded(String eventId, String merchantReference) {
        return event(eventId, "charge.succeeded", merchantReference, null);
    }
}
