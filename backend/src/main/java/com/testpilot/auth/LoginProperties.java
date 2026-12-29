package com.testpilot.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Dashboard login settings. Login uses the GitHub App's own "user authorization" (OAuth), so the
 * client ID is the App's ({@code testpilot.github.app-client-id}); only the secret is new.
 *
 * @param clientSecret  the App's client secret; empty = login turned off
 * @param githubWebUrl  where people sign in (changed in tests to a local fake server)
 * @param publicUrl     the dashboard's public address, e.g. {@code https://testpilot.vercel.app}.
 *                      Empty = work it out from each request (fine when the dashboard and the
 *                      backend share one address). Needed when the dashboard is on another host
 *                      that forwards to this backend (Vercel), because the backend then can't
 *                      see the address the browser used.
 */
@ConfigurationProperties(prefix = "testpilot.login")
public record LoginProperties(String clientSecret, String githubWebUrl, String publicUrl) {

    public LoginProperties {
        clientSecret = clientSecret == null ? "" : clientSecret;
        githubWebUrl = githubWebUrl == null || githubWebUrl.isBlank() ? "https://github.com" : githubWebUrl;
        publicUrl = publicUrl == null ? "" : publicUrl.strip().replaceAll("/+$", "");
        if (!publicUrl.isEmpty() && !publicUrl.startsWith("https://") && !publicUrl.startsWith("http://localhost")) {
            throw new IllegalArgumentException("testpilot.login.public-url must start with https://");
        }
    }

    /** Where GitHub sends the person back after sign-in. */
    public String redirectUri() {
        return (publicUrl.isEmpty() ? "{baseUrl}" : publicUrl) + "/login/oauth2/code/{registrationId}";
    }
}
