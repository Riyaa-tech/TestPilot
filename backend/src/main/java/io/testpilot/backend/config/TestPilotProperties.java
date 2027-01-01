package io.testpilot.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** Settings under {@code testpilot.*} in application.yml. */
@ConfigurationProperties("testpilot")
public record TestPilotProperties(String frontendUrl, String publicUrl, long maxRecordBytes, GitHub github,
                                  Workflow workflow, Oidc oidc, Ml ml, Selection selection) {

    public record GitHub(String webUrl, String apiUrl, String clientId, String clientSecret, List<String> scopes,
                         List<String> installScopes) {
        public boolean loginEnabled() {
            return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank();
        }
    }

    public record Workflow(String action, String javaVersion) {
    }

    public record Oidc(String issuer, String jwksUrl) {
    }

    public record Ml(String url, int timeoutSeconds) {
    }

    public record Selection(double threshold, double expandFloor) {
    }

    /**
     * TestPilot's public address (no trailing slash): what installed workflows call, and the
     * audience their OIDC tokens must name. The public URL if set, otherwise the dashboard URL.
     */
    public String serverUrl() {
        String url = publicUrl == null || publicUrl.isBlank() ? frontendUrl : publicUrl;
        return url.replaceAll("/+$", "");
    }
}
