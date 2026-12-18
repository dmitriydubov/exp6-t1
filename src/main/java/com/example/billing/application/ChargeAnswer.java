package com.example.billing.application;

import java.util.Optional;

/**
 * Charge state returned by the gateway.
 */
public record ChargeAnswer(String chargeId, GatewayChargeStatus status, Optional<String> declineCode) {
}
