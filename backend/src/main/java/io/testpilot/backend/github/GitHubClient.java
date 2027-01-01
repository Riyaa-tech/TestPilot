package io.testpilot.backend.github;

import io.testpilot.backend.config.TestPilotProperties;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The few GitHub REST API calls TestPilot makes, always with the signed-in user's own token:
 * list their repositories, and write the TestPilot workflow file (directly or as a pull request).
 */
@Component
public class GitHubClient {

    /** A GitHub API error: {@code status} is GitHub's HTTP status (0 if GitHub could not be reached). */
    public static class GitHubApiException extends RuntimeException {
        private final int status;

        public GitHubApiException(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    public record Repo(String fullName, String defaultBranch, boolean isPrivate, boolean canPush, String htmlUrl) {
    }

    public record RemoteFile(String sha, String content) {
    }

    private final RestClient rest;
    private final String api;

    public GitHubClient(TestPilotProperties props) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .proxy(ProxySelector.getDefault()).followRedirects(HttpClient.Redirect.NORMAL).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(20));
        this.api = props.github().apiUrl().replaceAll("/+$", "");
        this.rest = RestClient.builder().requestFactory(factory)
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("User-Agent", "testpilot").build();
    }

    /** Repositories the user owns, collaborates on or can see in their organizations (most recently pushed first). */
    public List<Repo> repositories(String token) {
        JsonNode list = send(HttpMethod.GET,
                "/user/repos?per_page=100&sort=pushed&affiliation=owner,collaborator,organization_member", token, null);
        List<Repo> out = new ArrayList<>();
        list.forEach(r -> out.add(repo(r)));
        return out;
    }

    public Repo repository(String owner, String repo, String token) {
        return repo(send(HttpMethod.GET, "/repos/" + seg(owner) + "/" + seg(repo), token, null));
    }

    /** A file on a branch, or empty if it does not exist there. */
    public Optional<RemoteFile> file(String owner, String repo, String path, String branch, String token) {
        try {
            JsonNode f = send(HttpMethod.GET, "/repos/" + seg(owner) + "/" + seg(repo) + "/contents/" + path(path)
                    + "?ref=" + URLEncoder.encode(branch, StandardCharsets.UTF_8), token, null);
            String content = new String(Base64.getMimeDecoder().decode(f.path("content").asString("")),
                    StandardCharsets.UTF_8);
            return Optional.of(new RemoteFile(f.get("sha").asString(), content));
        } catch (GitHubApiException e) {
            if (e.status() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /** Creates or replaces a file with one commit on {@code branch}; returns the commit's web address. */
    public String putFile(String owner, String repo, String path, String branch, String message, String content,
                          String existingSha, String token) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", message);
        body.put("content", Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
        body.put("branch", branch);
        if (existingSha != null) {
            body.put("sha", existingSha);
        }
        JsonNode r = send(HttpMethod.PUT, "/repos/" + seg(owner) + "/" + seg(repo) + "/contents/" + path(path),
                token, body);
        return r.path("commit").path("html_url").asString("");
    }

    public String branchHead(String owner, String repo, String branch, String token) {
        return send(HttpMethod.GET, "/repos/" + seg(owner) + "/" + seg(repo) + "/git/ref/heads/" + path(branch),
                token, null).path("object").path("sha").asString();
    }

    /** Creates a branch at {@code sha}; false if it already exists. */
    public boolean createBranch(String owner, String repo, String branch, String sha, String token) {
        try {
            send(HttpMethod.POST, "/repos/" + seg(owner) + "/" + seg(repo) + "/git/refs", token,
                    Map.of("ref", "refs/heads/" + branch, "sha", sha));
            return true;
        } catch (GitHubApiException e) {
            if (e.status() == 422) {
                return false;
            }
            throw e;
        }
    }

    /** Opens a pull request, or finds the open one from the same branch; returns its web address. */
    public String pullRequest(String owner, String repo, String head, String base, String title, String body,
                              String token) {
        try {
            return send(HttpMethod.POST, "/repos/" + seg(owner) + "/" + seg(repo) + "/pulls", token,
                    Map.of("title", title, "head", head, "base", base, "body", body))
                    .path("html_url").asString();
        } catch (GitHubApiException e) {
            if (e.status() != 422) {
                throw e;
            }
            JsonNode open = send(HttpMethod.GET, "/repos/" + seg(owner) + "/" + seg(repo) + "/pulls?state=open&head="
                    + URLEncoder.encode(owner + ":" + head, StandardCharsets.UTF_8), token, null);
            if (open.isArray() && !open.isEmpty()) {
                return open.get(0).path("html_url").asString();
            }
            throw e;
        }
    }

    private static Repo repo(JsonNode r) {
        JsonNode perms = r.path("permissions");
        boolean push = perms.path("push").asBoolean(false) || perms.path("maintain").asBoolean(false)
                || perms.path("admin").asBoolean(false);
        return new Repo(r.path("full_name").asString(), r.path("default_branch").asString("main"),
                r.path("private").asBoolean(false), push, r.path("html_url").asString());
    }

    private JsonNode send(HttpMethod method, String pathAndQuery, String token, Object body) {
        try {
            RestClient.RequestBodySpec spec = rest.method(method).uri(URI.create(api + pathAndQuery))
                    .headers(h -> {
                        if (token != null) {
                            h.setBearerAuth(token);
                        }
                    });
            if (body != null) {
                spec.contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(body);
            }
            JsonNode result = spec.retrieve().body(JsonNode.class);
            return result == null ? tools.jackson.databind.node.JsonNodeFactory.instance.objectNode() : result;
        } catch (RestClientResponseException e) {
            throw new GitHubApiException(e.getStatusCode().value(), e.getResponseBodyAsString());
        } catch (ResourceAccessException e) {
            throw new GitHubApiException(0, "GitHub could not be reached: " + e.getMessage());
        }
    }

    /** One path segment (owner or repository name), percent-encoded. */
    private static String seg(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** A path that may contain "/" (file path, branch name): each part encoded, the slashes kept. */
    private static String path(String p) {
        return Arrays.stream(p.split("/", -1)).map(GitHubClient::seg).collect(Collectors.joining("/"));
    }
}
