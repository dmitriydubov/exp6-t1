package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.RefundVerdict;

/**
 * Translates gateway responses of charges, refunds and their status lookups into verdicts.
 */
public final class GatewayVerdicts {

    private GatewayVerdicts() {
    }

    public static ChargeVerdict charge(GatewayResponse<ChargeAnswer> response) {
        return switch (response) {
            case GatewayResponse.Answered<ChargeAnswer>(ChargeAnswer answer) -> charge(answer);
            case GatewayResponse.Rejected<ChargeAnswer>(int httpStatus) -> ChargeVerdict.rejected(httpStatus);
            case GatewayResponse.Absent<ChargeAnswer>() -> ChargeVerdict.notCharged();
            case GatewayResponse.Unavailable<ChargeAnswer>() -> ChargeVerdict.unknown();
        };
    }

    public static RefundVerdict refund(GatewayResponse<RefundAnswer> response) {
        return switch (response) {
            case GatewayResponse.Answered<RefundAnswer>(RefundAnswer answer) -> refund(answer);
            case GatewayResponse.Rejected<RefundAnswer>(int httpStatus) -> RefundVerdict.rejected(httpStatus);
            case GatewayResponse.Absent<RefundAnswer>() -> RefundVerdict.notRefunded();
            case GatewayResponse.Unavailable<RefundAnswer>() -> RefundVerdict.unknown();
        };
    }

    private static ChargeVerdict charge(ChargeAnswer answer) {
        return switch (answer.status()) {
            case SUCCEEDED -> ChargeVerdict.paid(answer.chargeId());
            case PENDING -> ChargeVerdict.pending(answer.chargeId());
            case DECLINED -> ChargeVerdict.declined(answer.chargeId(), answer.declineCode().orElse(""));
        };
    }

    private static RefundVerdict refund(RefundAnswer answer) {
        return switch (answer.status()) {
            case SUCCEEDED -> RefundVerdict.succeeded(answer.refundId());
            case FAILED -> RefundVerdict.failed(answer.refundId());
        };
    }
}
