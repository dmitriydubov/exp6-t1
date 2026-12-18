package com.example.billing.adapter.web;

import com.example.billing.application.ChargeAnswer;
import com.example.billing.application.ChargeRequest;
import com.example.billing.application.GatewayRefundRequest;
import com.example.billing.application.GatewayResponse;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.RefundAnswer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Wraps the payment gateway bean and records, for every call, whether a database transaction was active on the thread.
 */
public final class GatewayTransactionProbe implements BeanPostProcessor {

    /** One gateway call and whether it ran inside a transaction. */
    public record Observation(String operation, boolean transactionActive) {
    }

    private final List<Observation> observations = new CopyOnWriteArrayList<>();

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof PaymentGateway gateway) {
            return new ProbingGateway(gateway);
        }
        return bean;
    }

    public List<Observation> observations() {
        return List.copyOf(observations);
    }

    public void clear() {
        observations.clear();
    }

    private final class ProbingGateway implements PaymentGateway {

        private final PaymentGateway delegate;

        private ProbingGateway(PaymentGateway delegate) {
            this.delegate = delegate;
        }

        @Override
        public GatewayResponse<ChargeAnswer> charge(ChargeRequest request) {
            return observe("charge", () -> delegate.charge(request));
        }

        @Override
        public GatewayResponse<ChargeAnswer> findCharge(String paymentId) {
            return observe("findCharge", () -> delegate.findCharge(paymentId));
        }

        @Override
        public GatewayResponse<RefundAnswer> refund(GatewayRefundRequest request) {
            return observe("refund", () -> delegate.refund(request));
        }

        @Override
        public GatewayResponse<RefundAnswer> findRefund(String refundId) {
            return observe("findRefund", () -> delegate.findRefund(refundId));
        }

        private <T> T observe(String operation, Supplier<T> call) {
            observations.add(new Observation(operation, TransactionSynchronizationManager.isActualTransactionActive()));
            return call.get();
        }
    }
}
