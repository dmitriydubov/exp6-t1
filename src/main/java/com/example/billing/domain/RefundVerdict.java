package com.example.billing.domain;

/**
 * Outcome of a refund reported by the gateway: the target refund status, the gateway refund and the failure reason.
 */
public record RefundVerdict(RefundStatus status, String gatewayRefundId, String failureReason) {

    public static RefundVerdict succeeded(String gatewayRefundId) {
        return new RefundVerdict(RefundStatus.SUCCEEDED, gatewayRefundId, null);
    }

    public static RefundVerdict failed(String gatewayRefundId) {
        return new RefundVerdict(RefundStatus.FAILED, gatewayRefundId, "FAILED");
    }

    public static RefundVerdict unknown() {
        return new RefundVerdict(RefundStatus.PENDING, null, null);
    }

    public static RefundVerdict rejected(int httpStatus) {
        return new RefundVerdict(RefundStatus.FAILED, null, "GATEWAY_REJECTED:" + httpStatus);
    }

    public static RefundVerdict notRefunded() {
        return new RefundVerdict(RefundStatus.FAILED, null, "NOT_REFUNDED");
    }
}
