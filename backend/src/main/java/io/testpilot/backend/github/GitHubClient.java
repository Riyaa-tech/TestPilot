package io.testpilot.backend.github;

import io.testpilot.backend.config.TestPilotProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads repository contents from the GitHub REST API: the commit a branch points to, the file tree
 * at a commit, and single files. Uses the user's GitHub token from the session when there is one
 * (needed for private repositories); public repositories also work without it.
 */
@Component
public class GitHubClient {

    public static final int MAX_FILE_BYTES = 1_000_000;

    public record TreeEntry(String path, long size) {
    }

    public record Tree(String commitSha, boolean truncated, List<TreeEntry> files) {
    }

    private final RestClient rest;

    public GitHubClient(TestPilotProperties props) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .proxy(ProxySelector.getDefault()).followRedirects(HttpClient.Redirect.NORMAL).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(20));
        this.rest = RestClient.builder().requestFactory(factory).baseUrl(props.github().apiUrl())
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .defaultHeader("User-Agent", "testpilot").build();
    }

    /** The commit SHA a branch, tag or SHA points to. */
    public String commitSha(String owner, String repo, String ref, String token) {
        JsonNode c = call(() -> rest.get().uri("/repos/{o}/{r}/commits/{ref}", owner, repo, ref)
                .headers(h -> auth(h, token)).header("Accept", "application/vnd.github+json")
                .retrieve().body(JsonNode.class), owner, repo);
        return c.get("sha").asString();
    }

    public Tree tree(String owner, String repo, String commitSha, String token) {
        JsonNode t = call(() -> rest.get().uri("/repos/{o}/{r}/git/trees/{sha}?recursive=1", owner, repo, commitSha)
                .headers(h -> auth(h, token)).header("Accept", "application/vnd.github+json")
                .retrieve().body(JsonNode.class), owner, repo);
        List<TreeEntry> files = new ArrayList<>();
        t.path("tree").forEach(e -> {
            if ("blob".equals(e.path("type").asString())) {
                files.add(new TreeEntry(e.get("path").asString(), e.path("size").asLong(0)));
            }
        });
        return new Tree(commitSha, t.path("truncated").asBoolean(false), files);
    }

    public String file(String owner, String repo, String path, String commitSha, String token) {
        byte[] body = call(() -> rest.get().uri(b -> b.path("/repos/{o}/{r}/contents/{path}")
                        .queryParam("ref", commitSha).build(owner, repo, path))
                .headers(h -> auth(h, token)).header("Accept", "application/vnd.github.raw+json")
                .retrieve().body(byte[].class), owner, repo);
        if (body == null) {
            return "";
        }
        if (body.length > MAX_FILE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "File is larger than 1 MB: open it on GitHub.");
        }
        return new String(body, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void auth(org.springframework.http.HttpHeaders h, String token) {
        if (token != null) {
            h.setBearerAuth(token);
        }
    }

    private static <T> T call(java.util.function.Supplier<T> request, String owner, String repo) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            HttpStatusCode s = e.getStatusCode();
            if (s.value() == 404) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "GitHub could not find " + owner + "/" + repo
                        + " (or this file/commit). If the repository is private, connect GitHub in Settings.");
            }
            if (s.value() == 403 || s.value() == 429) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "GitHub refused the request (rate limit or no access). Connect GitHub in Settings and try again.");
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub answered HTTP " + s.value() + ".");
        } catch (org.springframework.web.client.ResourceAccessException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub could not be reached.");
        }
    }
}
