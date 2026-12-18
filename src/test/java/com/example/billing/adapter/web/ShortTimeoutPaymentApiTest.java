package com.example.billing.adapter.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Payment HTTP test context with read-timeout 0.3 s and its own database: timeouts of charges and status lookups.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Tag("no-mutate")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        PaymentApiProperties.DATABASE + "payments-short" + PaymentApiProperties.DATABASE_OPTIONS,
        "billing.gateway.read-timeout=PT0.3S",
        PaymentApiProperties.FAST_BACKOFF,
        PaymentApiProperties.NO_BACKGROUND_RECONCILE
})
@Import(PaymentTestConfiguration.class)
public @interface ShortTimeoutPaymentApiTest {
}
