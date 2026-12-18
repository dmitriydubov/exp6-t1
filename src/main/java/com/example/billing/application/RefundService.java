package com.example.billing.application;

import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.RefundVerdict;

/**
 * Refunds a payment partially through the gateway: writes the refund, calls the gateway outside any transaction and
 * records the outcome; a refund the gateway left unknown stays {@code PENDING} unchanged.
 */
public class RefundService {

    private final RefundOpening opening;
    private final RefundSettlement settlement;
    private final GatewayCalls gateway;
    private final RefundRepository refunds;

    public RefundService(
            RefundOpening opening,
            RefundSettlement settlement,
            GatewayCalls gateway,
            RefundRepository refunds
    ) {
        this.opening = opening;
        this.settlement = settlement;
        this.gateway = gateway;
        this.refunds = refunds;
    }

    public RefundResult refund(RefundCommand command) {
        RefundStart start = opening.open(command.validate());
        if (start.replayed()) {
            return new RefundResult(start.refund(), true);
        }
        Refund pending = start.refund();
        return new RefundResult(close(pending, gateway.refund(pending, start.payment())), false);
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
