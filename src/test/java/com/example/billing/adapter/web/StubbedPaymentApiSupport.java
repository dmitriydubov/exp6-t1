package com.example.billing.adapter.web;

import com.example.billing.adapter.gateway.GatewayStub;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Payment integration tests against the gateway stub shared by the whole test run; the stub is reset before each test.
 */
public abstract class StubbedPaymentApiSupport extends PaymentApiSupport {

    protected static final GatewayStub STUB = GatewayStub.start();

    @DynamicPropertySource
    static void gatewayAddress(DynamicPropertyRegistry registry) {
        registry.add("billing.gateway.base-url", STUB::baseUrl);
    }

    @BeforeEach
    void resetStub() {
        STUB.reset();
    }
}
