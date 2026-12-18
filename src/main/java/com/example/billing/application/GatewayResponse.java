package com.example.billing.application;

/**
 * Classified answer of one gateway call.
 *
 * @param <T> parsed body of a successful answer
 */
public sealed interface GatewayResponse<T> {

    /**
     * Whether another call may give a different answer: timeouts, refused connections, 429, 5xx and unreadable bodies.
     */
    default boolean isTransient() {
        return false;
    }

    static <T> GatewayResponse<T> answered(T answer) {
        return new Answered<>(answer);
    }

    static <T> GatewayResponse<T> rejected(int httpStatus) {
        return new Rejected<>(httpStatus);
    }

    static <T> GatewayResponse<T> absent() {
        return new Absent<>();
    }

    static <T> GatewayResponse<T> unavailable() {
        return new Unavailable<>();
    }

    /** The gateway created or found the operation and returned its state. */
    record Answered<T>(T answer) implements GatewayResponse<T> {
    }

    /** The gateway refused the request; repeating it will not help. */
    record Rejected<T>(int httpStatus) implements GatewayResponse<T> {
    }

    /** The gateway has no operation with the requested reference. */
    record Absent<T>() implements GatewayResponse<T> {
    }

    /** The outcome is unknown: the call may be repeated. */
    record Unavailable<T>() implements GatewayResponse<T> {

        @Override
        public boolean isTransient() {
            return true;
        }
    }
}
