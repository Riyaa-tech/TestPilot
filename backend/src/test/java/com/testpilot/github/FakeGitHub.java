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

    public FakeGitHub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getRawPath();
            requests.add(new Request(exchange.getRequestMethod(), path,
                    exchange.getRequestHeaders().getFirst("Authorization"), body));
            String answer;
            int status;
            if (path.matches("/app/installations/\\d+/access_tokens")) {
                status = 201;
                answer = "{\"token\":\"" + INSTALLATION_TOKEN + "\",\"expires_at\":\"2999-01-01T00:00:00Z\"}";
            } else if (path.matches("/repos/[^/]+/[^/]+/check-runs")) {
                status = 201;
                answer = "{\"id\":1}";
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
