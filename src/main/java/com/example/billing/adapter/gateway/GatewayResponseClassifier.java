package com.example.billing.adapter.gateway;

import com.example.billing.application.GatewayResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Classifies gateway HTTP responses: creation answers {@code 201}, refuses with {@code 400}, {@code 409} or
 * {@code 422}; a lookup answers {@code 200} or {@code 404}; any other response leaves the outcome unknown.
 */
public final class GatewayResponseClassifier {

    private static final int OK = 200;
    private static final int CREATED = 201;
    private static final int BAD_REQUEST = 400;
    private static final int NOT_FOUND = 404;
    private static final int CONFLICT = 409;
    private static final int UNPROCESSABLE = 422;

    private GatewayResponseClassifier() {
    }

    public static <T> GatewayResponse<T> created(ClientHttpResponse response, Function<byte[], Optional<T>> reader)
            throws IOException {
        int status = response.getStatusCode().value();
        return switch (status) {
            case CREATED -> answered(response, reader);
            case BAD_REQUEST, CONFLICT, UNPROCESSABLE -> GatewayResponse.rejected(status);
            default -> GatewayResponse.unavailable();
        };
    }

    public static <T> GatewayResponse<T> lookup(ClientHttpResponse response, Function<byte[], Optional<T>> reader)
            throws IOException {
        return switch (response.getStatusCode().value()) {
            case OK -> answered(response, reader);
            case NOT_FOUND -> GatewayResponse.absent();
            default -> GatewayResponse.unavailable();
        };
    }

    private static <T> GatewayResponse<T> answered(ClientHttpResponse response, Function<byte[], Optional<T>> reader)
            throws IOException {
        return reader.apply(response.getBody().readAllBytes())
                .map(GatewayResponse::answered)
                .orElseGet(GatewayResponse::unavailable);
    }
}
