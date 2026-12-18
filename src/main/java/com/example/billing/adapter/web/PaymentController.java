package com.example.billing.adapter.web;

import com.example.billing.application.PayInvoiceCommand;
import com.example.billing.application.PaymentQueries;
import com.example.billing.application.PaymentService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoints for paying invoices through the payment gateway and reading payments.
 */
@RestController
public class PaymentController {

    private final PaymentService payments;
    private final PaymentQueries queries;

    public PaymentController(PaymentService payments, PaymentQueries queries) {
        this.payments = payments;
        this.queries = queries;
    }

    @PostMapping("/api/invoices/{invoiceId}/payments")
    public ResponseEntity<PaymentView> pay(
            @PathVariable("invoiceId") String invoiceId,
            @RequestBody PaymentRequest request
    ) {
        return PaymentViewMapper.toResponse(payments.pay(new PayInvoiceCommand(invoiceId, request.idempotencyKey())));
    }

    @GetMapping("/api/invoices/{invoiceId}/payments")
    public List<PaymentView> listByInvoice(@PathVariable("invoiceId") String invoiceId) {
        return queries.listByInvoice(invoiceId).stream().map(PaymentViewMapper::toView).toList();
    }

    @GetMapping("/api/payments/{paymentId}")
    public PaymentView get(@PathVariable("paymentId") String paymentId) {
        return PaymentViewMapper.toView(queries.getPayment(paymentId));
    }
}
