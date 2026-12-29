package com.testpilot.system;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the Python ML service lives and how long we wait for it. */
@ConfigurationProperties(prefix = "testpilot.ml-service")
public record MlServiceProperties(String url, Duration timeout, Duration scoringTimeout) {

    public MlServiceProperties {
        if (url == null || url.isBlank()) {
            url = "http://localhost:8000";
        }
        if (timeout == null) {
            timeout = Duration.ofSeconds(2);
        }
        if (scoringTimeout == null) {
            scoringTimeout = Duration.ofSeconds(30);
        }
    }
}
