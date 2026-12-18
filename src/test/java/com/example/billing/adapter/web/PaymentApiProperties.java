package com.example.billing.adapter.web;

/**
 * Property lines of the payment HTTP test contexts; every context has its own in-memory database.
 */
public final class PaymentApiProperties {

    public static final String DATABASE = "spring.datasource.url=jdbc:h2:mem:";
    public static final String DATABASE_OPTIONS =
            ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1";
    public static final String FAST_BACKOFF = "billing.gateway.initial-backoff=PT0.01S";
    public static final String NO_BACKGROUND_RECONCILE = "billing.payments.reconcile-interval=PT1H";

    private PaymentApiProperties() {
    }
}
