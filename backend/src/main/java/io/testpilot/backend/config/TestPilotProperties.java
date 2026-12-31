package io.testpilot.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** Settings under {@code testpilot.*} in application.yml. */
@ConfigurationProperties("testpilot")
public record TestPilotProperties(String frontendUrl, String publicUrl, long maxRecordBytes, GitHub github, Ml ml,
                                  Selection selection) {

    public record GitHub(String webUrl, String apiUrl, String clientId, String clientSecret, List<String> scopes) {
        public boolean loginEnabled() {
            return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank();
        }
    }

    public record Ml(String url, int timeoutSeconds) {
    }

    public record Selection(double threshold, double expandFloor) {
    }
}
