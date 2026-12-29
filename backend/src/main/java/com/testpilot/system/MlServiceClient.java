package com.testpilot.system;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/**
 * Talks to the Python ML service: its health, and policy P's shadow scores ({@link #shadowP}).
 * Every call fails soft: a down service never breaks the backend or the live answer.
 */
@Component
public class MlServiceClient {

    private static final Logger log = LoggerFactory.getLogger(MlServiceClient.class);

    private final RestClient restClient;
    private final RestClient scoringClient;

    public MlServiceClient(MlServiceProperties properties) {
        this.restClient = client(properties.url(), properties.timeout(), properties.timeout());
        // Scoring a large repository's history takes longer than a health check.
        this.scoringClient = client(properties.url(), properties.timeout(), properties.scoringTimeout());
    }

    private static RestClient client(String url, Duration connect, Duration read) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connect);
        factory.setReadTimeout(read);
        return RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    /**
     * Policy P's shadow answer for one change, or empty if the service is down, has no model, or
     * rejects the request. Never used to decide which tests run.
     */
    public Optional<JsonNode> shadowP(Map<String, Object> request) {
        try {
            return Optional.ofNullable(scoringClient.post().uri("/v1/shadow/p")
                .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(JsonNode.class));
        } catch (RestClientException e) {
            log.warn("ML service shadow scoring failed: {}", e.getMessage());
            return Optional.empty();
        }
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
