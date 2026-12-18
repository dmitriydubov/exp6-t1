package com.example.billing.application;

import com.example.billing.domain.Payment;

/**
 * Pays an invoice through the gateway: writes the payment, calls the gateway outside any transaction and records the
 * outcome.
 */
public class PaymentService {

    private final PaymentOpening opening;
    private final PaymentSettlement settlement;
    private final GatewayCalls gateway;

    public PaymentService(PaymentOpening opening, PaymentSettlement settlement, GatewayCalls gateway) {
        this.opening = opening;
        this.settlement = settlement;
        this.gateway = gateway;
    }

    public PaymentResult pay(PayInvoiceCommand command) {
        PaymentResult opened = opening.open(command.validate());
        if (opened.replayed()) {
            return opened;
        }
        Payment pending = opened.payment();
        return new PaymentResult(settlement.recordCharge(pending, gateway.charge(pending)), false);
    }
}
