package com.example.billing.adapter.web;

import com.example.billing.application.RefundCommand;
import com.example.billing.application.RefundService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoints for partial refunds of a payment.
 */
@RestController
@RequestMapping("/api/payments/{paymentId}/refunds")
public class RefundController {

    private final RefundService refunds;

    public RefundController(RefundService refunds) {
        this.refunds = refunds;
    }

    @PostMapping
    public ResponseEntity<RefundView> refund(
            @PathVariable("paymentId") String paymentId,
            @RequestBody RefundRequest request
    ) {
        RefundCommand command = new RefundCommand(paymentId, request.idempotencyKey(), request.amount());
        return PaymentViewMapper.toResponse(refunds.refund(command));
    }

    @GetMapping
    public List<RefundView> list(@PathVariable("paymentId") String paymentId) {
        return refunds.listByPayment(paymentId).stream()
                .map(refund -> PaymentViewMapper.toView(refund, false))
                .toList();
    }
}
