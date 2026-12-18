package com.example.billing.domain;

/**
 * Outcome of a charge reported by the gateway: the target payment status, the gateway charge and the failure reason.
 * An absent {@code chargeId} keeps the one the payment already has.
 */
public record ChargeVerdict(PaymentStatus status, String chargeId, String failureReason) {

    public static ChargeVerdict paid(String chargeId) {
        return new ChargeVerdict(PaymentStatus.SUCCEEDED, chargeId, null);
    }

    public static ChargeVerdict pending(String chargeId) {
        return new ChargeVerdict(PaymentStatus.PENDING, chargeId, null);
    }

    public static ChargeVerdict unknown() {
        return new ChargeVerdict(PaymentStatus.PENDING, null, null);
    }

    public static ChargeVerdict declined(String chargeId, String declineCode) {
        return new ChargeVerdict(PaymentStatus.FAILED, chargeId, "DECLINED:" + declineCode);
    }

    public static ChargeVerdict rejected(int httpStatus) {
        return new ChargeVerdict(PaymentStatus.FAILED, null, "GATEWAY_REJECTED:" + httpStatus);
    }

    public static ChargeVerdict notCharged() {
        return new ChargeVerdict(PaymentStatus.FAILED, null, "NOT_CHARGED");
    }
}
