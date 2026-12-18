package com.example.billing.application;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

/**
 * Gateway double: answers from per-operation scripts (the last answer repeats) and records every request.
 */
public final class ScriptedPaymentGateway implements PaymentGateway {

    private final Deque<GatewayResponse<ChargeAnswer>> charges = new ArrayDeque<>();
    private final Deque<GatewayResponse<ChargeAnswer>> chargeLookups = new ArrayDeque<>();
    private final Deque<GatewayResponse<RefundAnswer>> refundsScript = new ArrayDeque<>();
    private final Deque<GatewayResponse<RefundAnswer>> refundLookups = new ArrayDeque<>();
    public final List<ChargeRequest> chargeRequests = new ArrayList<>();
    public final List<String> chargeLookupIds = new ArrayList<>();
    public final List<GatewayRefundRequest> refundRequests = new ArrayList<>();
    public final List<String> refundLookupIds = new ArrayList<>();
    private Consumer<String> onCall = operation -> { };

    @SafeVarargs
    public final void scriptCharges(GatewayResponse<ChargeAnswer>... responses) {
        charges.clear();
        charges.addAll(List.of(responses));
    }

    @SafeVarargs
    public final void scriptChargeLookups(GatewayResponse<ChargeAnswer>... responses) {
        chargeLookups.clear();
        chargeLookups.addAll(List.of(responses));
    }

    @SafeVarargs
    public final void scriptRefunds(GatewayResponse<RefundAnswer>... responses) {
        refundsScript.clear();
        refundsScript.addAll(List.of(responses));
    }

    @SafeVarargs
    public final void scriptRefundLookups(GatewayResponse<RefundAnswer>... responses) {
        refundLookups.clear();
        refundLookups.addAll(List.of(responses));
    }

    public void onCall(Consumer<String> hook) {
        this.onCall = hook;
    }

    @Override
    public GatewayResponse<ChargeAnswer> charge(ChargeRequest request) {
        chargeRequests.add(request);
        onCall.accept("charge");
        return next(charges);
    }

    @Override
    public GatewayResponse<ChargeAnswer> findCharge(String paymentId) {
        chargeLookupIds.add(paymentId);
        onCall.accept("findCharge");
        return next(chargeLookups);
    }

    @Override
    public GatewayResponse<RefundAnswer> refund(GatewayRefundRequest request) {
        refundRequests.add(request);
        onCall.accept("refund");
        return next(refundsScript);
    }

    @Override
    public GatewayResponse<RefundAnswer> findRefund(String refundId) {
        refundLookupIds.add(refundId);
        onCall.accept("findRefund");
        return next(refundLookups);
    }

    private static <T> GatewayResponse<T> next(Deque<GatewayResponse<T>> script) {
        return script.size() > 1 ? script.poll() : script.peek();
    }
}
