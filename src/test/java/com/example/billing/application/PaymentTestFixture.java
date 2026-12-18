package com.example.billing.application;

import com.example.billing.adapter.gateway.JacksonWebhookPayloadParser;
import com.example.billing.domain.Account;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Payment services wired over in-memory ports, a scripted gateway and a recording pause; the clock stands at T0.
 */
public final class PaymentTestFixture {

    public static final Instant T0 = Instant.parse("2027-03-10T12:00:00Z");
    public static final String SECRET = "local-dev-secret";

    public final BillingTestFixture billing = new BillingTestFixture();
    public final InMemoryPaymentRepository payments = billing.payments;
    public final InMemoryRefundRepository refunds = new InMemoryRefundRepository();
    public final InMemoryOutboxRepository outbox = new InMemoryOutboxRepository();
    public final InMemoryGatewayEventRepository gatewayEvents = new InMemoryGatewayEventRepository();
    public final ScriptedPaymentGateway gateway = new ScriptedPaymentGateway();
    public final RecordingPause pause = new RecordingPause();
    public final OutboxWriter outboxWriter = new OutboxWriter(outbox, billing.ids, billing.clock);
    public final InvoicePaymentGuard guard = new InvoicePaymentGuard(billing.invoices, payments);
    public final PaymentSettlement paymentSettlement = new PaymentSettlement(guard, payments,
            new PaymentJournal(billing.invoices, outboxWriter, billing.auditService), billing.clock);
    public final RefundSettlement refundSettlement =
            new RefundSettlement(payments, refunds, outboxWriter, billing.auditService, billing.clock);
    public final PaymentQueries paymentQueries = new PaymentQueries(billing.invoiceService, payments, refunds);
    public final WebhookService webhookService = new WebhookService(
            new WebhookSignature(new WebhookSettings(SECRET, Duration.ofMinutes(5)), billing.clock),
            new JacksonWebhookPayloadParser(JsonMapper.builder().build()),
            new WebhookIntake(gatewayEvents, payments, paymentSettlement, billing.clock));
    public final PaymentService paymentService;
    public final RefundService refundService;
    public final ReconciliationService reconciliation;
    private int accounts;

    public PaymentTestFixture() {
        this(new RetryPolicy(3, Duration.ofMillis(200)));
    }

    public PaymentTestFixture(RetryPolicy policy) {
        GatewayCalls calls = new GatewayCalls(gateway, new GatewayRetrier(policy, pause));
        paymentService = new PaymentService(new PaymentOpening(payments, guard, billing.ids, billing.clock),
                paymentSettlement, calls);
        refundService = new RefundService(new RefundOpening(payments, refunds, billing.ids, billing.clock),
                refundSettlement, calls, refunds);
        reconciliation = new ReconciliationService(payments, refunds,
                new StuckOperationResolver(calls, paymentSettlement, refundSettlement), Duration.ofMinutes(15),
                billing.clock);
        billing.planService.create(new CreatePlanCommand("PAY_M", "Pay monthly", "GROWTH", "MONTHLY", "60.25", 100L,
                "0.10"));
        gateway.scriptCharges(succeeded("ch_1"));
        gateway.scriptRefunds(refundSucceeded("re_1"));
    }

    /** A new organisation with a {@code PAY_M} x 2 subscription; its start invoice is {@code OPEN} for 120.50. */
    public Invoice openInvoice() {
        accounts++;
        Account account = billing.accountService.create(new CreateAccountCommand("org-pay-" + accounts, "Org"));
        return billing.subscriptionService.create(
                new CreateSubscriptionCommand(account.id(), "PAY_M", 2, "2027-03-01")).initialInvoice();
    }

    public Payment pay(Invoice invoice, String key) {
        return paymentService.pay(new PayInvoiceCommand(invoice.id(), key)).payment();
    }

    public Invoice invoice(String id) {
        return billing.invoiceService.getById(id);
    }

    public void setNow(Instant now) {
        billing.setNow(now);
    }

    public static GatewayResponse<ChargeAnswer> succeeded(String chargeId) {
        return GatewayResponse.answered(new ChargeAnswer(chargeId, GatewayChargeStatus.SUCCEEDED, Optional.empty()));
    }

    public static GatewayResponse<ChargeAnswer> pendingCharge(String chargeId) {
        return GatewayResponse.answered(new ChargeAnswer(chargeId, GatewayChargeStatus.PENDING, Optional.empty()));
    }

    public static GatewayResponse<ChargeAnswer> declined(String chargeId, String declineCode) {
        return GatewayResponse.answered(
                new ChargeAnswer(chargeId, GatewayChargeStatus.DECLINED, Optional.ofNullable(declineCode)));
    }

    public static GatewayResponse<RefundAnswer> refundSucceeded(String refundId) {
        return GatewayResponse.answered(new RefundAnswer(refundId, GatewayRefundStatus.SUCCEEDED));
    }

    public static GatewayResponse<RefundAnswer> refundFailed(String refundId) {
        return GatewayResponse.answered(new RefundAnswer(refundId, GatewayRefundStatus.FAILED));
    }
}
