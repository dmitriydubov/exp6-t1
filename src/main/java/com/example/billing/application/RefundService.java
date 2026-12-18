package com.example.billing.application;

import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.RefundVerdict;
import java.util.List;

/**
 * Refunds a payment partially through the gateway: writes the refund, calls the gateway outside any transaction and
 * records the outcome; reads refunds of a payment.
 */
public class RefundService {

    private final RefundOpening opening;
    private final RefundSettlement settlement;
    private final GatewayRetrier retrier;
    private final PaymentGateway gateway;
    private final PaymentRepository payments;
    private final RefundRepository refunds;

    public RefundService(
            RefundOpening opening,
            RefundSettlement settlement,
            GatewayRetrier retrier,
            PaymentGateway gateway,
            PaymentRepository payments,
            RefundRepository refunds
    ) {
        this.opening = opening;
        this.settlement = settlement;
        this.retrier = retrier;
        this.gateway = gateway;
        this.payments = payments;
        this.refunds = refunds;
    }

    public RefundResult refund(RefundCommand command) {
        RefundStart start = opening.open(command);
        if (start.replayed()) {
            return new RefundResult(start.refund(), true);
        }
        Refund pending = start.refund();
        GatewayCallResult<RefundAnswer> call =
                retrier.call(() -> gateway.refund(GatewayRefundRequest.of(pending, start.payment())));
        return new RefundResult(close(pending, GatewayVerdicts.refund(call.response())), false);
    }

    public List<Refund> listByPayment(String rawPaymentId) {
        String id = InputValidator.requireKey(rawPaymentId, "paymentId");
        String paymentId = payments.findById(id).orElseThrow(() -> BillingException.notFound(id)).id();
        return refunds.findByPayment(paymentId);
    }

    private Refund close(Refund pending, RefundVerdict verdict) {
        if (verdict.status() == RefundStatus.PENDING) {
            return reread(pending.id());
        }
        return settlement.settle(pending, verdict).orElseGet(() -> reread(pending.id()));
    }

    private Refund reread(String refundId) {
        return refunds.findById(refundId).orElseThrow(() -> BillingException.notFound(refundId));
    }
}
