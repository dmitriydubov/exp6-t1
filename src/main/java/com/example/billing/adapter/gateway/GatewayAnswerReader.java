package com.example.billing.adapter.gateway;

import com.example.billing.application.ChargeAnswer;
import com.example.billing.application.GatewayChargeStatus;
import com.example.billing.application.GatewayRefundStatus;
import com.example.billing.application.RefundAnswer;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads charge and refund bodies of the gateway; a body that does not fit the contract (unknown status, identifier
 * empty or longer than 200 characters, decline code longer than 200 characters) is empty.
 */
public class GatewayAnswerReader {

    private static final int MAX_REFERENCE_LENGTH = 200;
    private static final Map<String, GatewayChargeStatus> CHARGE_STATUSES = byName(GatewayChargeStatus.values());
    private static final Map<String, GatewayRefundStatus> REFUND_STATUSES = byName(GatewayRefundStatus.values());

    private final JsonMapper json;

    public GatewayAnswerReader(JsonMapper json) {
        this.json = json;
    }

    public Optional<ChargeAnswer> charge(byte[] body) {
        return readObject(body).flatMap(GatewayAnswerReader::toCharge);
    }

    public Optional<RefundAnswer> refund(byte[] body) {
        return readObject(body).flatMap(GatewayAnswerReader::toRefund);
    }

    private Optional<JsonNode> readObject(byte[] body) {
        try {
            return Optional.of(json.readTree(body)).filter(JsonNode::isObject);
        } catch (JacksonException unreadable) {
            return Optional.empty();
        }
    }

    private static Optional<ChargeAnswer> toCharge(JsonNode node) {
        JsonNode declineCode = node.path("declineCode");
        if (!isAbsent(declineCode) && !isBoundedText(declineCode)) {
            return Optional.empty();
        }
        Optional<String> code = Optional.of(declineCode).filter(JsonNode::isString).map(JsonNode::stringValue);
        return reference(node.path("chargeId")).flatMap(chargeId -> status(node.path("status"), CHARGE_STATUSES)
                .map(status -> new ChargeAnswer(chargeId, status, code)));
    }

    private static Optional<RefundAnswer> toRefund(JsonNode node) {
        return reference(node.path("refundId")).flatMap(refundId -> status(node.path("status"), REFUND_STATUSES)
                .map(status -> new RefundAnswer(refundId, status)));
    }

    private static Optional<String> reference(JsonNode node) {
        return Optional.of(node).filter(GatewayAnswerReader::isBoundedText).map(JsonNode::stringValue)
                .filter(text -> !text.isBlank());
    }

    private static <E> Optional<E> status(JsonNode node, Map<String, E> known) {
        return Optional.ofNullable(known.get(node.stringValue("")));
    }

    private static boolean isAbsent(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    private static boolean isBoundedText(JsonNode node) {
        return node.isString() && node.stringValue().length() <= MAX_REFERENCE_LENGTH;
    }

    private static <E extends Enum<E>> Map<String, E> byName(E[] values) {
        return Arrays.stream(values).collect(Collectors.toUnmodifiableMap(Enum::name, Function.identity()));
    }
}
