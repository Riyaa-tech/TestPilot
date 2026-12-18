package com.testpilot.github;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.interfaces.RSAPrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Talks to the GitHub REST API as the TestPilot GitHub App.
 *
 * <p>Two steps (GitHub's documented flow):
 * <ol>
 *   <li>an <b>App JWT</b>, signed with the App's private key, valid for 9 minutes;</li>
 *   <li>exchanged for an <b>installation token</b> (valid 1 hour), narrowed to one repository
 *       and only the permissions asked for. Tokens stay in memory and are never logged.</li>
 * </ol>
 * Without a client id or private key the client is disabled and every call is skipped.
 */
@Component
public class GitHubAppClient {

    private static final Logger log = LoggerFactory.getLogger(GitHubAppClient.class);
    private static final Duration RENEW_BEFORE_EXPIRY = Duration.ofMinutes(5);

    private record CachedToken(String token, Instant expiresAt) {
    }

    private final String clientId;
    private final RSAPrivateKey privateKey;
    private final RestClient http;
    private final Clock clock;
    private final Map<String, CachedToken> tokens = new ConcurrentHashMap<>();

    public GitHubAppClient(GitHubProperties props) {
        this.clientId = props.appClientId();
        this.privateKey = loadKey(props.privateKeyPath());
        this.clock = Clock.systemUTC();
        SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
        timeouts.setConnectTimeout(Duration.ofSeconds(5));
        timeouts.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().baseUrl(props.apiUrl()).requestFactory(timeouts)
            .defaultHeader("Accept", "application/vnd.github+json")
            .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
            .defaultHeader("User-Agent", "TestPilot")
            .build();
        if (!isEnabled()) {
            log.warn("GitHub App credentials not configured: TestPilot won't call the GitHub API");
        }
    }

    public boolean isEnabled() {
        return !clientId.isBlank() && privateKey != null;
    }

    /**
     * Creates a completed check run on a commit ({@code checks: write}).
     *
     * @param conclusion one of GitHub's conclusions, e.g. "success" or "neutral"
     */
    public void createCheckRun(long installationId, long repoId, String fullName, String sha,
                               String conclusion, String title, String summary) {
        String[] ownerAndName = fullName.split("/", 2);
        if (ownerAndName.length != 2) {
            throw new IllegalArgumentException("repository name must be owner/name");
        }
        String token = installationToken(installationId, repoId, Map.of("checks", "write"));
        // Owner and name as separate variables: a single {fullName} would encode "/" as %2F.
        http.post().uri("/repos/{owner}/{repo}/check-runs", ownerAndName[0], ownerAndName[1])
            .header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("name", "TestPilot", "head_sha", sha, "status", "completed",
                         "conclusion", conclusion,
                         "output", Map.of("title", title, "summary", summary)))
            .retrieve().toBodilessEntity();
    }

    /** An installation token for one repository with only {@code permissions}; cached. */
    String installationToken(long installationId, long repoId, Map<String, String> permissions) {
        String key = installationId + "/" + repoId + "/" + permissions;
        Instant now = clock.instant();
        CachedToken cached = tokens.get(key);
        if (cached != null && now.isBefore(cached.expiresAt().minus(RENEW_BEFORE_EXPIRY))) {
            return cached.token();
        }
        JsonNode answer = http.post()
            .uri("/app/installations/{id}/access_tokens", installationId)
            .header("Authorization", "Bearer " + appJwt(now))
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("repository_ids", List.of(repoId), "permissions", permissions))
            .retrieve().body(JsonNode.class);
        if (answer == null || !answer.hasNonNull("token")) {
            throw new IllegalStateException("GitHub returned no installation token");
        }
        CachedToken fresh = new CachedToken(answer.get("token").asString(),
                Instant.parse(answer.path("expires_at").asString(now.plus(Duration.ofHours(1)).toString())));
        tokens.put(key, fresh);
        return fresh.token();
    }

    /**
     * The App's own JWT. Issued 60 s in the past against clock drift (as GitHub advises) and
     * valid 9 minutes, under GitHub's 10-minute maximum.
     */
    String appJwt(Instant now) {
        if (!isEnabled()) {
            throw new IllegalStateException("GitHub App credentials not configured");
        }
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
            .issuer(clientId)
            .issueTime(Date.from(now.minusSeconds(60)))
            .expirationTime(Date.from(now.plus(Duration.ofMinutes(9))))
            .build();
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner(privateKey));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("could not sign the App JWT", e);
        }
    }

    private static RSAPrivateKey loadKey(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        try {
            return PemKeys.readRsaPrivateKey(Files.readString(Path.of(path)));
        } catch (IOException e) {
            throw new IllegalStateException("cannot read the GitHub App private key file", e);
        }
    }
}
