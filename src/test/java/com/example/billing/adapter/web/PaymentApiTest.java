package com.example.billing.adapter.web;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The shared payment HTTP test context: gateway stub, test clock, read-timeout 5 s, fast backoff, no background
 * reconciliation during the tests.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Tag("no-mutate")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        PaymentApiProperties.DATABASE + "payments-api" + PaymentApiProperties.DATABASE_OPTIONS,
        "billing.gateway.read-timeout=PT5S",
        PaymentApiProperties.FAST_BACKOFF,
        PaymentApiProperties.NO_BACKGROUND_RECONCILE
})
@Import(PaymentTestConfiguration.class)
public @interface PaymentApiTest {
}
