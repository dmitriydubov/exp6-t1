package com.example.billing.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("risk-money")
@Tag("risk-input-cost")
@Tag("risk-storage")
class AmountValidatorTest {

    @ParameterizedTest(name = "[{0}] -> {1}")
    @CsvSource({"0.01, 0.01", "30, 30.00", "' 30.5 ', 30.50", "999999999999.99, 999999999999.99", "1E+2, 100.00",
        "30.100, 30.10"})
    @DisplayName("AC-26: a positive amount with at most two decimals and twelve integer digits is accepted")
    void acceptsAmount(String raw, String expected) {
        assertEquals(expected, AmountValidator.requirePositiveAmount(raw, "amount").toString());
    }

    @ParameterizedTest(name = "[{0}]")
    @NullSource
    @ValueSource(strings = {"", "  ", "0.00", "-1.00", "-0.00", "30.001", "abc", "1000000000000.00", "1E+12",
        "1E-20000000", "1E+2147483647"})
    @DisplayName("AC-26: zero, negatives, extra decimals, non-numbers and amounts beyond NUMERIC(14, 2) are VALIDATION")
    void rejectsAmount(String raw) {
        BillingException refusal = assertThrows(BillingException.class,
                () -> AmountValidator.requirePositiveAmount(raw, "amount"));

        assertEquals("amount", refusal.detail());
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"1E+20000000", "9999999999999999999999999999999999999999999999999999999999999999"})
    @DisplayName("AC-26: an amount of huge magnitude or 64 digits is refused in less than a second")
    void hugeMagnitudeIsCheap(String raw) {
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> assertThrows(BillingException.class,
                () -> AmountValidator.requirePositiveAmount(raw, "amount")));
    }

    @ParameterizedTest(name = "length {0}")
    @ValueSource(ints = {65})
    @DisplayName("AC-26: an amount longer than 64 characters is VALIDATION amount")
    void rejectsLongText(int length) {
        assertThrows(BillingException.class,
                () -> AmountValidator.requirePositiveAmount("0".repeat(length - 1) + "1", "amount"));
    }
}
