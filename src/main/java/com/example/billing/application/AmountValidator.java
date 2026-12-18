package com.example.billing.application;

import com.example.billing.domain.Money;
import java.math.BigDecimal;

/**
 * Parses a positive money amount that fits {@code NUMERIC(14, 2)}; the order of magnitude is checked before scaling.
 */
public final class AmountValidator {

    private static final int MAX_LENGTH = 64;
    private static final long MAX_INTEGER_DIGITS = 12;
    private static final int MAX_FRACTION_DIGITS = 2;

    private AmountValidator() {
    }

    public static Money requirePositiveAmount(String raw, String field) {
        BigDecimal value = parse(InputValidator.requireBounded(raw, MAX_LENGTH, field), field);
        if (!fitsMoneyColumn(value) || value.signum() <= 0) {
            throw BillingException.invalid(field);
        }
        return Money.ofDecimal(value);
    }

    private static BigDecimal parse(String trimmed, String field) {
        try {
            return new BigDecimal(trimmed);
        } catch (NumberFormatException ex) {
            throw BillingException.invalid(field, ex);
        }
    }

    private static boolean fitsMoneyColumn(BigDecimal value) {
        return (long) value.precision() - value.scale() <= MAX_INTEGER_DIGITS
                && value.stripTrailingZeros().scale() <= MAX_FRACTION_DIGITS;
    }
}
