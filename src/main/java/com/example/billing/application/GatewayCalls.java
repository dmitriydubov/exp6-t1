package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundVerdict;

/**
 * Gateway operations of payments and refunds: charges and refunds are retried after transient failures, status lookups
 * are one call each.
 */
public class GatewayCalls {

    private final PaymentGateway gateway;
    private final GatewayRetrier retrier;

    public GatewayCalls(PaymentGateway gateway, GatewayRetrier retrier) {
        this.gateway = gateway;
        this.retrier = retrier;
    }

    public GatewayCallResult<ChargeAnswer> charge(Payment payment) {
        ChargeRequest request = ChargeRequest.of(payment);
        return retrier.call(() -> gateway.charge(request));
    }

    public RefundVerdict refund(Refund refund, Payment payment) {
        GatewayRefundRequest request = GatewayRefundRequest.of(refund, payment);
        return GatewayVerdicts.refund(retrier.call(() -> gateway.refund(request)).response());
    }

    public ChargeVerdict chargeStatus(Payment payment) {
        return GatewayVerdicts.charge(gateway.findCharge(payment.id()));
    }

    public RefundVerdict refundStatus(Refund refund) {
        return GatewayVerdicts.refund(gateway.findRefund(refund.id()));
    }
}
