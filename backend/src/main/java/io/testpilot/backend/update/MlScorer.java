package io.testpilot.backend.update;

import io.testpilot.analyzer.features.TestFeatures;
import io.testpilot.analyzer.select.Scorer;
import io.testpilot.backend.config.TestPilotProperties;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Calls the Python ML service ({@code POST /score}) with the analyzer's features. */
@Component
public class MlScorer implements Scorer {

    private final RestClient rest;
    private volatile String lastVersion = "unknown";

    public MlScorer(TestPilotProperties props) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                // HTTP/1.1: on plain http the JDK client otherwise tries an "h2c" upgrade, and the
                // Python server (uvicorn) then loses the request body (HTTP 422 "body missing").
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(props.ml().timeoutSeconds()));
        this.rest = RestClient.builder().requestFactory(factory).baseUrl(props.ml().url()).build();
    }

    @Override
    public Map<String, Double> score(Collection<TestFeatures> tests) {
        List<Map<String, Object>> rows = tests.stream()
                .map(t -> Map.<String, Object>of("testClass", t.testClass(), "features", t.asMap())).toList();
        JsonNode body = rest.post().uri("/score").body(Map.of("tests", rows)).retrieve().body(JsonNode.class);
        if (body == null || !body.has("scores")) {
            throw new IllegalStateException("ML service gave no scores");
        }
        lastVersion = body.path("modelVersion").asString("unknown");
        Map<String, Double> scores = new HashMap<>();
        body.get("scores").properties().forEach(e -> scores.put(e.getKey(), e.getValue().asDouble()));
        return scores;
    }

    @Override
    public String version() {
        return lastVersion;
    }

    /** For the status endpoint: the model the service has loaded, or null if it is down. */
    public JsonNode health() {
        try {
            return rest.get().uri("/health").retrieve().body(JsonNode.class);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
