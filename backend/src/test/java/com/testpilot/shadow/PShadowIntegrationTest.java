package com.testpilot.shadow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import com.testpilot.TestcontainersConfig;
import com.testpilot.github.FakeGitHub;
import com.testpilot.github.TestTokens;
import com.testpilot.jobs.JobWorker;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Policy P in shadow mode, with a fake ML service: what the backend sends, what it stores, how
 * the row is scored, and that a down ML service or a Layer 0 reason never loosens anything.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TestTokens.class})
class PShadowIntegrationTest {

    static final FakeGitHub GITHUB = startGitHub();
    static final FakeMl ML = new FakeMl();

    static final long REPO = 501;
    static final String BASE = "b".repeat(40);
    static final String HEAD = "c".repeat(40);
    static final String RESULTS = """
        {"runKind":"FULL","classes":[
          {"name":"com.bank.InterestTest","tests":3,"failures":1,"errors":0,"skipped":0,"timeMs":840},
          {"name":"com.bank.AccountTest","tests":2,"failures":0,"errors":0,"skipped":0,"timeMs":160}]}""";

    /** P's answer in the fake: InterestTest selected (risk 0.4), AccountTest skipped. */
    static final String SELECTIVE = """
        {"selector":"P_shadow","modelVersion":"p-tcpci-v1","decision":"SELECTIVE","reason":"risk budget",
         "tests":[{"test":"com.bank.InterestTest","probability":0.4,"selected":true,
                   "reasons":["reaches changed code (distance 1)"]},
                  {"test":"com.bank.AccountTest","probability":0.001,"selected":false,
                   "reasons":["no earlier runs recorded"]}]}""";

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) throws IOException {
        registry.add("testpilot.github.api-url", GITHUB::url);
        registry.add("testpilot.github.app-client-id", () -> "Iv1.testclient");
        String keyPath = FakeGitHub.writePkcs8Pem(TestTokens.GITHUB_KEY).toString();
        registry.add("testpilot.github.private-key-path", () -> keyPath);
        registry.add("testpilot.ml-service.url", ML::url);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JobWorker worker;

    @AfterAll
    static void stop() {
        GITHUB.close();
        ML.server.stop(0);
    }

    @BeforeEach
    void setUp() throws IOException {
        jdbc.update("TRUNCATE installations, repositories, commits, webhook_deliveries, selections, "
                    + "test_cases, jobs RESTART IDENTITY CASCADE");
        long inst = jdbc.queryForObject("INSERT INTO installations (github_installation_id, account_login) "
                                        + "VALUES (78, 'demo-org') RETURNING id", Long.class);
        jdbc.update("INSERT INTO repositories (installation_id, github_repo_id, full_name) "
                    + "VALUES (?, ?, 'demo-org/bank')", inst, REPO);
        GITHUB.requests().clear();
        GITHUB.archives.clear();
        GITHUB.parents.clear();
        GITHUB.archives.put(BASE, BankProject.zip(BankProject.base()));
        GITHUB.archives.put(HEAD, BankProject.zip(BankProject.head()));
        GITHUB.parents.put(HEAD, BASE);
        ML.requests.clear();
        ML.status = 200;
        ML.answer = SELECTIVE;
    }

    @Test
    void recordsPsAnswerWithProbabilitiesAndScoresIt() throws Exception {
        long selection = select(HEAD, 1);
        worker.runPending(5);

        assertThat(ML.requests).hasSize(1);
        String request = ML.requests.get(0);
        assertThat((List<Object>) JsonPath.read(request, "$.tests[?(@.test=='com.bank.InterestTest')].distance"))
            .containsExactly(1);
        assertThat((List<Object>) JsonPath.read(request, "$.tests[?(@.test=='com.bank.AccountTest')].distance"))
            .containsExactly((Object) null);
        assertThat((Integer) JsonPath.read(request, "$.change.filesChanged")).isEqualTo(1);
        assertThat((List<Object>) JsonPath.read(request, "$.history")).isEmpty();

        Map<String, Object> row = p(selection);
        assertThat(row).containsEntry("full_suite", false).containsEntry("tests", "com.bank.InterestTest")
            .containsEntry("decision", "SELECTIVE").containsEntry("model", "p-tcpci-v1");

        upload(selection, HEAD, 1, RESULTS);

        assertThat(p(selection)).containsEntry("scored", true).containsEntry("caught", 1)
            .containsEntry("failing_classes", 1);
        // Live answer unchanged: always the full suite.
        assertThat(jdbc.queryForObject("SELECT decision FROM selections WHERE id = ?", String.class, selection))
            .isEqualTo("FULL");
    }

    @Test
    void sendsOnlyEarlierFullRunsAsHistory() throws Exception {
        long earlier = select(HEAD, 10);
        upload(earlier, HEAD, 10, RESULTS);
        long later = select(HEAD, 11);
        ML.requests.clear();

        worker.runPending(10);

        String forLater = ML.requests.stream()
            .filter(r -> !((List<Object>) JsonPath.read(r, "$.history")).isEmpty()).findFirst().orElseThrow();
        assertThat((List<Object>) JsonPath.read(forLater, "$.history[?(@.testClass=='com.bank.InterestTest')].outcome"))
            .containsExactly("failed");
        assertThat((List<Object>) JsonPath.read(forLater, "$.history[*].build")).containsOnly(1);
        assertThat(p(later)).containsEntry("decision", "SELECTIVE");
    }

    @Test
    void aDownMlServiceSkipsPButKeepsTheOtherSelectors() throws Exception {
        ML.status = 503;
        ML.answer = "{\"detail\":\"no model loaded\"}";
        long selection = select(HEAD, 1);

        worker.runPending(5);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM shadow_selections WHERE selector = 'P_shadow'",
                                       Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM shadow_selections WHERE selection_id = ?",
                                       Long.class, selection)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM jobs", String.class)).isEqualTo("DONE");
    }

    @Test
    void aLayer0ReasonMeansFullSuiteEvenIfTheModelWouldSelect() throws Exception {
        Map<String, String> head = BankProject.head();
        head.put("pom.xml", "<project><version>2</version></project>\n");
        GITHUB.archives.put(HEAD, BankProject.zip(head));
        long selection = select(HEAD, 1);

        worker.runPending(5);

        assertThat(p(selection)).containsEntry("full_suite", true);
    }

    @Test
    void noBaseCommitIsRecordedAsFullWithoutAskingTheModel() throws Exception {
        GITHUB.parents.clear();
        long selection = select(HEAD, 1);

        worker.runPending(5);

        assertThat(ML.requests).isEmpty();
        assertThat(p(selection)).containsEntry("full_suite", true)
            .containsEntry("reason", "change analysis unavailable");
    }

    private Map<String, Object> p(long selectionId) {
        return jdbc.queryForMap("""
                SELECT full_suite, array_to_string(selected_tests, ',') AS tests, evaluated_at IS NOT NULL AS scored,
                       failing_classes, caught, details->>'decision' AS decision, details->>'reason' AS reason,
                       details->>'modelVersion' AS model
                FROM shadow_selections WHERE selection_id = ? AND selector = 'P_shadow'""", selectionId);
    }

    private long select(String sha, long run) throws Exception {
        String answer = mvc.perform(post("/api/v1/selections")
                .header("Authorization", "Bearer " + TestTokens.token(REPO, sha, run, c -> { })))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(answer, "$.selectionId")).longValue();
    }

    private void upload(long selectionId, String sha, long run, String results) throws Exception {
        mvc.perform(post("/api/v1/runs/" + selectionId + "/results")
                .header("Authorization", "Bearer " + TestTokens.token(REPO, sha, run, c -> { }))
                .contentType(MediaType.APPLICATION_JSON).content(results))
            .andExpect(status().isCreated());
    }

    private static FakeGitHub startGitHub() {
        try {
            return new FakeGitHub();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A stand-in for the Python ML service: records each request, returns a canned answer. */
    static final class FakeMl {
        final HttpServer server;
        final List<String> requests = new CopyOnWriteArrayList<>();
        volatile int status = 200;
        volatile String answer = "{}";

        FakeMl() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.createContext("/v1/shadow/p", exchange -> {
                requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] body = answer.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }
    }
}
