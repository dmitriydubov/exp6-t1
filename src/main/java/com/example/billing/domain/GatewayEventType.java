package com.example.billing.domain;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Charge event types the payment gateway delivers by webhook, with their wire names.
 */
public enum GatewayEventType {
    CHARGE_SUCCEEDED("charge.succeeded"),
    CHARGE_DECLINED("charge.declined");

    private static final Map<String, GatewayEventType> BY_WIRE_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(GatewayEventType::wireName, Function.identity()));

    private final String wireName;

    GatewayEventType(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static Optional<GatewayEventType> fromWireName(String wireName) {
        return Optional.ofNullable(BY_WIRE_NAME.get(wireName));
    }
}
