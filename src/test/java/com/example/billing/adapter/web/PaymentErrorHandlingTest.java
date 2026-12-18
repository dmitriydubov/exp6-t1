package com.example.billing.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.example.billing.adapter.web.ApiViews.ErrorView;
import com.example.billing.application.BillingException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

@Tag("risk-infra-errors")
@Tag("risk-contract")
class PaymentErrorHandlingTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    @DisplayName("AC-42: lock timeouts and lock failures answer 409 CONCURRENT_MODIFICATION transaction")
    void transientDatabaseErrorsAreConflicts() {
        ResponseEntity<ErrorView> lock = handler.handleTransientDatabase(new CannotAcquireLockException("lock"));
        ResponseEntity<ErrorView> timeout = handler.handleTransientDatabase(new QueryTimeoutException("timeout"));

        assertEquals(HttpStatus.CONFLICT, lock.getStatusCode());
        assertEquals(new ErrorView("CONCURRENT_MODIFICATION", "transaction"), lock.getBody());
        assertEquals(HttpStatus.CONFLICT, timeout.getStatusCode());
        assertEquals(new ErrorView("CONCURRENT_MODIFICATION", "transaction"), timeout.getBody());
    }

    @Test
    @DisplayName("AC-42: the handler covers concurrency failures and query timeouts, a plain RuntimeException stays a 500")
    void handlerScope() throws NoSuchMethodException {
        ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(ApiExceptionHandler.class);

        assertEquals("handleTransientDatabase",
                resolver.resolveMethod(new CannotAcquireLockException("lock")).getName());
        assertEquals("handleTransientDatabase",
                resolver.resolveMethod(new OptimisticLockingFailureException("version")).getName());
        assertEquals("handleTransientDatabase", resolver.resolveMethod(new QueryTimeoutException("t")).getName());
        assertNull(resolver.resolveMethod(new IllegalStateException("control")));
    }

    @Test
    @DisplayName("AC-14: signature refusals answer 401 with the code and the field name only")
    void unauthorizedRefusal() {
        ResponseEntity<ErrorView> refusal =
                handler.handleBilling(BillingException.unauthorized("STALE_SIGNATURE", "t"));

        assertEquals(HttpStatus.UNAUTHORIZED, refusal.getStatusCode());
        assertEquals(new ErrorView("STALE_SIGNATURE", "t"), refusal.getBody());
    }
}
