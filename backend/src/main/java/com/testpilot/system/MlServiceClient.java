package com.testpilot.system;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Talks to the Python ML service. In M2 it only checks that the service is reachable.
 * Scoring calls are added in M6.
 */
@Component
public class MlServiceClient {

    private static final Logger log = LoggerFactory.getLogger(MlServiceClient.class);

    private final RestClient restClient;

    public MlServiceClient(MlServiceProperties properties) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.timeout());
        factory.setReadTimeout(properties.timeout());
        this.restClient = RestClient.builder()
            .baseUrl(properties.url())
            .requestFactory(factory)
            .build();
    }

    /** Returns the ML service's health payload, or a DOWN status if it cannot be reached. */
    public Map<String, Object> health() {
        try {
            Map<String, Object> body = restClient.get().uri("/health").retrieve().body(Map.class);
            return body != null ? body : Map.of("status", "UNKNOWN");
        } catch (RestClientException e) {
            log.warn("ML service health check failed: {}", e.getMessage());
            return Map.of("status", "DOWN");
        }
    }
}
