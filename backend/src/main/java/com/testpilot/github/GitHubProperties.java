package com.testpilot.github;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * GitHub settings. Secrets come from environment variables or secret files, never from Git.
 *
 * @param webhookSecret  shared secret GitHub uses to sign webhooks (empty = reject all webhooks)
 * @param maxWebhookBytes largest webhook body accepted (GitHub caps payloads at 25 MB)
 * @param apiUrl         GitHub REST API base URL (changed in tests to a local fake server)
 * @param appClientId    the GitHub App's client ID, used as the issuer of App JWTs
 * @param privateKeyPath path to the App's private key (PEM); empty = GitHub API calls disabled
 * @param oidc           settings for verifying GitHub Actions OIDC tokens
 */
@ConfigurationProperties(prefix = "testpilot.github")
public record GitHubProperties(
        String webhookSecret,
        Long maxWebhookBytes,
        String apiUrl,
        String appClientId,
        String privateKeyPath,
        Oidc oidc) {

    public GitHubProperties {
        webhookSecret = webhookSecret == null ? "" : webhookSecret;
        maxWebhookBytes = maxWebhookBytes == null ? 25L * 1024 * 1024 : maxWebhookBytes;
        apiUrl = apiUrl == null || apiUrl.isBlank() ? "https://api.github.com" : apiUrl;
        appClientId = appClientId == null ? "" : appClientId;
        privateKeyPath = privateKeyPath == null ? "" : privateKeyPath;
        oidc = oidc == null ? new Oidc(null, null, null, null) : oidc;
    }

    /**
     * @param issuer   expected {@code iss} claim of Actions tokens
     * @param jwksUri  where GitHub publishes the keys that sign those tokens
     * @param audience expected {@code aud} claim; the Action asks GitHub for a token with this
     *                 audience, so a token minted for another service can't be replayed here
     * @param clockSkew allowed clock difference when checking expiry
     */
    public record Oidc(String issuer, String jwksUri, String audience, Duration clockSkew) {
        public Oidc {
            issuer = issuer == null ? "https://token.actions.githubusercontent.com" : issuer;
            jwksUri = jwksUri == null
                    ? "https://token.actions.githubusercontent.com/.well-known/jwks" : jwksUri;
            audience = audience == null ? "testpilot" : audience;
            clockSkew = clockSkew == null ? Duration.ofSeconds(30) : clockSkew;
        }
    }
}
