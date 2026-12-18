package com.example.billing.application;

/**
 * Last gateway response of an operation and the number of calls made for it.
 */
public record GatewayCallResult<T>(GatewayResponse<T> response, int attempts) {
}
