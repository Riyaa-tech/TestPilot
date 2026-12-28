package com.testpilot.github;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.testpilot.shadow.ArchiveSnapshot;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.interfaces.RSAPrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    /** For archive downloads: streams the body, never follows redirects by itself. */
    private final HttpClient download = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final String apiUrl;
    private final Clock clock;
    private final Map<String, CachedToken> tokens = new ConcurrentHashMap<>();

    public GitHubAppClient(GitHubProperties props) {
        this.clientId = props.appClientId();
        this.privateKey = loadKey(props.privateKeyPath());
        this.clock = Clock.systemUTC();
        this.apiUrl = props.apiUrl().replaceAll("/+$", "");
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
        String[] ownerAndName = ownerAndName(fullName);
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

    private static final Map<String, String> READ_CODE = Map.of("contents", "read");

    /** The first parent of a commit ({@code contents: read}), or empty for a root commit. */
    public Optional<String> parentSha(long installationId, long repoId, String fullName,
                                      String sha) {
        String[] repo = ownerAndName(fullName);
        String token = installationToken(installationId, repoId, READ_CODE);
        JsonNode commit = http.get().uri("/repos/{owner}/{repo}/commits/{sha}", repo[0], repo[1],
                                         requireSha(sha))
            .header("Authorization", "Bearer " + token).retrieve().body(JsonNode.class);
        JsonNode parents = commit == null ? null : commit.path("parents");
        if (parents == null || parents.isEmpty()) {
            return Optional.empty();
        }
        String parent = parents.get(0).path("sha").asString("");
        return parent.matches("[0-9a-f]{40}") ? Optional.of(parent) : Optional.empty();
    }

    /**
     * Downloads the files of one commit ({@code contents: read}, one repository) and reads them
     * in memory with {@link ArchiveSnapshot}'s safety limits.
     *
     * <p>GitHub answers with a redirect to a short-lived download address. The redirect is
     * followed by hand: only to GitHub's own hosts, and <b>without</b> our token, which the
     * download address doesn't need.
     */
    public ArchiveSnapshot downloadSnapshot(long installationId, long repoId, String fullName,
                                            String sha, ArchiveSnapshot.Limits limits)
            throws IOException {
        String[] repo = ownerAndName(fullName);
        String token = installationToken(installationId, repoId, READ_CODE);
        URI first = URI.create(apiUrl + "/repos/" + enc(repo[0]) + "/" + enc(repo[1])
                               + "/zipball/" + requireSha(sha));
        try {
            HttpResponse<InputStream> answer = download.send(HttpRequest.newBuilder(first)
                    .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + token)
                    .header("X-GitHub-Api-Version", "2022-11-28").header("User-Agent", "TestPilot")
                    .GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            if (answer.statusCode() / 100 == 3) {
                answer.body().close();
                URI target = answer.headers().firstValue("Location").map(URI::create)
                    .orElseThrow(() -> new IOException("redirect without a location"));
                if (!allowedDownloadHost(target)) {
                    throw new IOException("redirect to an unexpected host");
                }
                answer = download.send(HttpRequest.newBuilder(target).timeout(Duration.ofMinutes(5))
                        .header("User-Agent", "TestPilot").GET().build(),
                        HttpResponse.BodyHandlers.ofInputStream());
            }
            if (answer.statusCode() != 200) {
                answer.body().close();
                throw new IOException("archive download failed: HTTP " + answer.statusCode());
            }
            try (InputStream body = answer.body()) {
                return ArchiveSnapshot.read(body, sha, limits);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    /** GitHub's download host, or the configured API host itself (a local fake in tests). */
    boolean allowedDownloadHost(URI target) {
        URI api = URI.create(apiUrl);
        boolean sameAsApi = api.getHost() != null && api.getHost().equals(target.getHost())
            && api.getPort() == target.getPort() && api.getScheme().equals(target.getScheme());
        boolean codeload = "https".equals(target.getScheme())
            && "codeload.github.com".equals(target.getHost());
        return sameAsApi || codeload;
    }

    private static String[] ownerAndName(String fullName) {
        String[] parts = fullName.split("/", 2);
        if (parts.length != 2 || !parts[0].matches("[A-Za-z0-9._-]+")
                || !parts[1].matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("repository name must be owner/name");
        }
        return parts;
    }

    private static String requireSha(String sha) {
        if (sha == null || !sha.matches("[0-9a-f]{40}")) {
            throw new IllegalArgumentException("not a commit sha");
        }
        return sha;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    /** Where the App is installed. {@code suspended}: an owner paused it. */
    public record Installation(long id, String accountLogin, boolean suspended) {
    }

    /** A repository an installation covers. */
    public record InstalledRepository(long id, String fullName, String defaultBranch) {
    }

    /** Pages read per list (100 items each), against runaway loops. */
    static final int MAX_PAGES = 20;

    /** Every installation of this App (signed with the App's own JWT). */
    public List<Installation> installations() {
        List<Installation> all = new java.util.ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode list = http.get().uri("/app/installations?per_page=100&page={p}", page)
                .header("Authorization", "Bearer " + appJwt(clock.instant()))
                .retrieve().body(JsonNode.class);
            if (list == null || !list.isArray() || list.isEmpty()) {
                break;
            }
            list.forEach(i -> all.add(new Installation(i.path("id").asLong(),
                    i.path("account").path("login").asString(""), !i.path("suspended_at").isNull()
                        && !i.path("suspended_at").isMissingNode())));
            if (list.size() < 100) {
                break;
            }
        }
        return all;
    }

    /** The repositories one installation covers ({@code metadata: read}, the smallest permission). */
    public List<InstalledRepository> installationRepositories(long installationId) {
        JsonNode answer = http.post()
            .uri("/app/installations/{id}/access_tokens", installationId)
            .header("Authorization", "Bearer " + appJwt(clock.instant()))
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("permissions", Map.of("metadata", "read")))
            .retrieve().body(JsonNode.class);
        if (answer == null || !answer.hasNonNull("token")) {
            throw new IllegalStateException("GitHub returned no installation token");
        }
        String token = answer.get("token").asString();
        List<InstalledRepository> all = new java.util.ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode body = http.get().uri("/installation/repositories?per_page=100&page={p}", page)
                .header("Authorization", "Bearer " + token).retrieve().body(JsonNode.class);
            JsonNode repos = body == null ? null : body.path("repositories");
            if (repos == null || !repos.isArray() || repos.isEmpty()) {
                break;
            }
            repos.forEach(r -> all.add(new InstalledRepository(r.path("id").asLong(),
                    r.path("full_name").asString(""), r.path("default_branch").asString(null))));
            if (repos.size() < 100) {
                break;
            }
        }
        return all;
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
