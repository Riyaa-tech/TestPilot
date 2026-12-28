package com.testpilot.github;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A stand-in for api.github.com in tests: answers the two calls TestPilot makes and records
 * every request, so tests can check exactly what would have been sent to GitHub.
 */
public final class FakeGitHub implements AutoCloseable {

    public record Request(String method, String path, String authorization, String body) {
    }

    public static final String INSTALLATION_TOKEN = "ghs_fakeInstallationToken";

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    /** Zip archives served per commit sha, and each commit's parent. */
    public final Map<String, byte[]> archives = new ConcurrentHashMap<>();
    public final Map<String, String> parents = new ConcurrentHashMap<>();
    /** The signed-in person (GET /user), and per installation id the repositories they can see. */
    public volatile String user = "{\"id\":9001,\"login\":\"asha\",\"avatar_url\":\"https://avatars.example/asha\"}";
    public final Map<Long, String> userRepositories = new ConcurrentHashMap<>();
    /** If true, the person's installation list fails (GitHub trouble during login). */
    public volatile boolean userApiDown;
    public static final String USER_TOKEN = "ghu_fakeUserToken";
    /** GET /app/installations answer (null = 404), and per installation id its repositories. */
    public volatile String appInstallations;
    public final Map<Long, String> installationRepositories = new ConcurrentHashMap<>();
    private volatile long lastTokenInstallation;
    /** If set, zipball redirects go to this host instead (to test the host check). */
    public volatile String redirectHost;

    public FakeGitHub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getRawPath();
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null && query.contains("page=") && !query.contains("page=1") && path.startsWith("/user/")) {
                path = "/empty-page"; // only one page of results
            }
            requests.add(new Request(exchange.getRequestMethod(), path,
                    exchange.getRequestHeaders().getFirst("Authorization"), body));
            String answer;
            int status;
            if (path.matches("/app/installations/\\d+/access_tokens")) {
                lastTokenInstallation = Long.parseLong(path.split("/")[3]);
                status = 201;
                answer = "{\"token\":\"" + INSTALLATION_TOKEN + "\",\"expires_at\":\"2999-01-01T00:00:00Z\"}";
            } else if (path.matches("/repos/[^/]+/[^/]+/check-runs")) {
                status = 201;
                answer = "{\"id\":1}";
            } else if (path.matches("/repos/[^/]+/[^/]+/zipball/[0-9a-f]{40}")) {
                // Like GitHub: a redirect to a short-lived download address.
                String sha = path.substring(path.lastIndexOf('/') + 1);
                exchange.getResponseHeaders().add("Location",
                        redirectHost != null ? redirectHost + "/archive/" + sha
                                             : url() + "/download/" + sha + ".zip");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
                return;
            } else if (path.matches("/download/[0-9a-f]{40}\\.zip")) {
                byte[] zip = archives.get(path.substring(10, 50));
                exchange.sendResponseHeaders(zip == null ? 404 : 200, zip == null ? -1 : zip.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    if (zip != null) {
                        out.write(zip);
                    }
                }
                return;
            } else if (path.matches("/repos/[^/]+/[^/]+/commits/[0-9a-f]{40}")) {
                String parent = parents.get(path.substring(path.lastIndexOf('/') + 1));
                status = 200;
                answer = parent == null ? "{\"parents\":[]}"
                                        : "{\"parents\":[{\"sha\":\"" + parent + "\"}]}";
            } else if (path.equals("/app/installations")) {
                status = appInstallations == null ? 404 : 200;
                answer = appInstallations == null ? "{}" : appInstallations;
            } else if (path.equals("/installation/repositories")) {
                status = 200;
                answer = "{\"repositories\":" + installationRepositories.getOrDefault(lastTokenInstallation, "[]") + "}";
            } else if (path.equals("/login/oauth/access_token")) {
                status = 200;
                answer = "{\"access_token\":\"" + USER_TOKEN + "\",\"token_type\":\"bearer\",\"scope\":\"\"}";
            } else if (path.equals("/user")) {
                status = 200;
                answer = user;
            } else if (path.equals("/user/installations")) {
                status = userApiDown ? 500 : 200;
                answer = "{\"installations\":[" + String.join(",", userRepositories.keySet().stream()
                    .map(id -> "{\"id\":" + id + "}").toList()) + "]}";
            } else if (path.matches("/user/installations/\\d+/repositories")) {
                status = 200;
                long id = Long.parseLong(path.split("/")[3]);
                answer = "{\"repositories\":" + userRepositories.getOrDefault(id, "[]") + "}";
            } else {
                status = 404;
                answer = "{}";
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public List<Request> requests() {
        return requests;
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /** Writes {@code key}'s private part as a PKCS#8 PEM file and returns its path. */
    public static Path writePkcs8Pem(KeyPair key) throws IOException {
        String pem = "-----BEGIN PRIVATE KEY-----\n"
            + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(key.getPrivate().getEncoded())
            + "\n-----END PRIVATE KEY-----\n";
        Path file = Files.createTempFile("testpilot-app-key", ".pem");
        Files.writeString(file, pem);
        file.toFile().deleteOnExit();
        return file;
    }
}
