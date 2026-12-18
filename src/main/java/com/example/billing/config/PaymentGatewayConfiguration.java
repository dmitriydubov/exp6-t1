package com.example.billing.config;

import com.example.billing.adapter.gateway.RestClientPaymentGateway;
import com.example.billing.adapter.scheduling.ThreadSleepPause;
import com.example.billing.application.GatewayCalls;
import com.example.billing.application.GatewayRetrier;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.RetryPolicy;
import java.net.http.HttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the HTTP client of the payment gateway with its timeouts and the gateway calls with their retry policy.
 */
@Configuration
@EnableConfigurationProperties({GatewayProperties.class, PaymentsProperties.class, OutboxProperties.class})
public class PaymentGatewayConfiguration {

    @Bean(destroyMethod = "close")
    public HttpClient paymentGatewayHttpClient(GatewayProperties properties) {
        return HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Bean
    public PaymentGateway paymentGateway(HttpClient paymentGatewayHttpClient, GatewayProperties properties) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(paymentGatewayHttpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        RestClient client = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build();
        return new RestClientPaymentGateway(client, JsonMapper.builder().build(), properties.currency());
    }

    @Bean
    public GatewayCalls gatewayCalls(PaymentGateway paymentGateway, GatewayProperties properties) {
        RetryPolicy policy = new RetryPolicy(properties.maxAttempts(), properties.initialBackoff());
        return new GatewayCalls(paymentGateway, new GatewayRetrier(policy, new ThreadSleepPause()));
    }
}
