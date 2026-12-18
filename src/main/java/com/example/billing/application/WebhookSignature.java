package com.example.billing.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Verifies the {@code Gateway-Signature} header of a webhook: format, age of {@code t} and HMAC-SHA256 of
 * {@code <t>.<raw body>} compared in constant time.
 */
public class WebhookSignature {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String HEADER_NAME = "Gateway-Signature";
    private static final String INVALID = "INVALID_SIGNATURE";
    private static final Pattern HEADER = Pattern.compile("t=(\\d{1,18}),v1=([^,\\s]{1,128})");

    private final SecretKeySpec key;
    private final Duration tolerance;
    private final Clock clock;

    public WebhookSignature(WebhookSettings settings, Clock clock) {
        this.key = new SecretKeySpec(settings.secret().getBytes(StandardCharsets.UTF_8), ALGORITHM);
        this.tolerance = settings.tolerance();
        this.clock = clock;
    }

    public void verify(String header, byte[] body) {
        Matcher parts = HEADER.matcher(Objects.requireNonNullElse(header, ""));
        if (!parts.matches()) {
            throw BillingException.unauthorized(INVALID, HEADER_NAME);
        }
        verifyParts(parts.group(1), parts.group(2), body);
    }

    private void verifyParts(String timestamp, String signature, byte[] body) {
        if (isStale(Long.parseLong(timestamp))) {
            throw BillingException.unauthorized("STALE_SIGNATURE", "t");
        }
        if (!MessageDigest.isEqual(expected(timestamp, body), signature.getBytes(StandardCharsets.UTF_8))) {
            throw BillingException.unauthorized(INVALID, "v1");
        }
    }

    private boolean isStale(long epochSeconds) {
        Instant now = clock.instant();
        Duration skew = Duration.ofSeconds(now.getEpochSecond(), now.getNano()).minusSeconds(epochSeconds).abs();
        return skew.compareTo(tolerance) > 0;
    }

    private byte[] expected(String timestamp, byte[] body) {
        Mac mac = newMac();
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(mac.doFinal(body)).getBytes(StandardCharsets.UTF_8);
    }

    private Mac newMac() {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac;
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 is not available", ex);
        }
    }
}
