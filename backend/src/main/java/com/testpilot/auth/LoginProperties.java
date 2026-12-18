package com.testpilot.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Dashboard login settings. Login uses the GitHub App's own "user authorization" (OAuth), so the
 * client ID is the App's ({@code testpilot.github.app-client-id}); only the secret is new.
 *
 * @param clientSecret  the App's client secret; empty = login turned off
 * @param githubWebUrl  where people sign in (changed in tests to a local fake server)
 */
@ConfigurationProperties(prefix = "testpilot.login")
public record LoginProperties(String clientSecret, String githubWebUrl) {

    public LoginProperties {
        clientSecret = clientSecret == null ? "" : clientSecret;
        githubWebUrl = githubWebUrl == null || githubWebUrl.isBlank() ? "https://github.com" : githubWebUrl;
    }
}
