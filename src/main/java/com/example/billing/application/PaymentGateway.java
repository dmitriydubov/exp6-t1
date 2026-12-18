package com.example.billing.application;

/**
 * External payment gateway: one call per method, no retries; failures are reported as responses, not exceptions.
 */
public interface PaymentGateway {

    GatewayResponse<ChargeAnswer> charge(ChargeRequest request);

    GatewayResponse<ChargeAnswer> findCharge(String paymentId);

    GatewayResponse<RefundAnswer> refund(GatewayRefundRequest request);

    GatewayResponse<RefundAnswer> findRefund(String refundId);
}
