package com.example.billing.adapter.web;

import com.example.billing.application.PaymentResult;
import com.example.billing.application.RefundResult;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * Maps payments and refunds to HTTP views; a new operation answers {@code 202} while {@code PENDING} and {@code 201}
 * otherwise, a replay answers {@code 200}.
 */
public final class PaymentViewMapper {

    private PaymentViewMapper() {
    }

    public static ResponseEntity<PaymentView> toResponse(PaymentResult result) {
        Payment payment = result.payment();
        HttpStatus status = result.replayed() ? HttpStatus.OK : newOperationStatus(payment.status());
        return ResponseEntity.status(status).body(toView(payment, result.replayed()));
    }

    public static ResponseEntity<RefundView> toResponse(RefundResult result) {
        Refund refund = result.refund();
        HttpStatus status = result.replayed() ? HttpStatus.OK : newOperationStatus(refund.status());
        return ResponseEntity.status(status).body(toView(refund, result.replayed()));
    }

    public static PaymentView toView(Payment payment) {
        return toView(payment, false);
    }

    public static RefundView toView(Refund refund) {
        return toView(refund, false);
    }

    public static PaymentView toView(Payment payment, boolean replayed) {
        return new PaymentView(
                payment.id(),
                payment.invoiceId(),
                payment.accountId(),
                payment.amount().toString(),
                payment.refundedAmount().toString(),
                payment.status().name(),
                payment.chargeId(),
                payment.failureReason(),
                payment.attempts(),
                payment.createdAt().toString(),
                payment.updatedAt().toString(),
                replayed
        );
    }

    public static RefundView toView(Refund refund, boolean replayed) {
        return new RefundView(
                refund.id(),
                refund.paymentId(),
                refund.amount().toString(),
                refund.status().name(),
                refund.gatewayRefundId(),
                refund.failureReason(),
                refund.createdAt().toString(),
                refund.updatedAt().toString(),
                replayed
        );
    }

    private static HttpStatus newOperationStatus(PaymentStatus status) {
        return status == PaymentStatus.PENDING ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
    }

    private static HttpStatus newOperationStatus(RefundStatus status) {
        return status == RefundStatus.PENDING ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
    }
}
