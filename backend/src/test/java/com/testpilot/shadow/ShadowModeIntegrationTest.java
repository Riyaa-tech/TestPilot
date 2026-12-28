package com.testpilot.shadow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.testpilot.TestcontainersConfig;
import com.testpilot.github.FakeGitHub;
import com.testpilot.github.TestTokens;
import com.testpilot.jobs.JobWorker;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * Shadow mode end to end: selection → analysis job (code from a fake GitHub) → full results
 * upload → each selector scored → line in the check run.
 */
@SpringBootTest(properties = "testpilot.jobs.scheduler-enabled=false")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TestTokens.class})
class ShadowModeIntegrationTest {

    static final FakeGitHub GITHUB = start();
    static final long REPO = 500;
    static final String BASE = "b".repeat(40);
    static final String HEAD = "c".repeat(40);

    /** InterestTest fails (840 ms), AccountTest passes (160 ms). */
    static final String RESULTS = """
        {"runKind":"FULL","classes":[
          {"name":"com.bank.InterestTest","tests":3,"failures":1,"errors":0,"skipped":0,"timeMs":840},
          {"name":"com.bank.AccountTest","tests":2,"failures":0,"errors":0,"skipped":0,"timeMs":160}]}""";

    @DynamicPropertySource
    static void github(DynamicPropertyRegistry registry) throws IOException {
        registry.add("testpilot.github.api-url", GITHUB::url);
        registry.add("testpilot.github.app-client-id", () -> "Iv1.testclient");
        String keyPath = FakeGitHub.writePkcs8Pem(TestTokens.GITHUB_KEY).toString();
        registry.add("testpilot.github.private-key-path", () -> keyPath);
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
    }

    @BeforeEach
    void setUp() throws IOException {
        jdbc.update("TRUNCATE installations, repositories, commits, webhook_deliveries, selections, "
                    + "test_cases, jobs RESTART IDENTITY CASCADE");
        long inst = jdbc.queryForObject("INSERT INTO installations (github_installation_id, account_login) "
                                        + "VALUES (77, 'demo-org') RETURNING id", Long.class);
        jdbc.update("INSERT INTO repositories (installation_id, github_repo_id, full_name) "
                    + "VALUES (?, ?, 'demo-org/bank')", inst, REPO);
        GITHUB.requests().clear();
        GITHUB.archives.clear();
        GITHUB.parents.clear();
        GITHUB.archives.put(BASE, BankProject.zip(BankProject.base()));
        GITHUB.archives.put(HEAD, BankProject.zip(BankProject.head()));
        GITHUB.parents.put(HEAD, BASE);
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

    private Map<String, Object> shadow(long selectionId, String selector) {
        return jdbc.queryForMap("""
                SELECT full_suite, array_to_string(selected_tests, ',') AS tests, evaluated_at IS NOT NULL AS scored,
                       failing_classes, caught, array_to_string(missed_tests, ',') AS missed,
                       classes_run, classes_selected, selected_ms, total_ms
                FROM shadow_selections WHERE selection_id = ? AND selector = ?""", selectionId, selector);
    }

    private long downloads() {
        return GITHUB.requests().stream().filter(r -> r.path().contains("/zipball/")).count();
    }

    @Test
    void analysesTheChangeAndScoresEachSelectorAgainstTheFullRun() throws Exception {
        long selection = select(HEAD, 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM jobs WHERE type = 'SHADOW_ANALYSIS'", Long.class))
            .isEqualTo(1);

        assertThat(worker.runPending(5)).isEqualTo(1);

        var analysis = jdbc.queryForMap("""
                SELECT status, base_sha, array_to_string(impacted_tests, ',') AS impacted,
                       cardinality(full_suite_reasons) AS reasons, files_changed, test_classes_found
                FROM change_analyses""");
        assertThat(analysis).containsEntry("status", "DONE").containsEntry("base_sha", BASE)
            .containsEntry("impacted", "com.bank.InterestTest").containsEntry("reasons", 0)
            .containsEntry("files_changed", 1).containsEntry("test_classes_found", 2);
        assertThat(jdbc.queryForObject("SELECT parent_sha FROM commits", String.class)).isEqualTo(BASE);
        assertThat(shadow(selection, ShadowSelectors.B2)).containsEntry("scored", false)
            .containsEntry("tests", "com.bank.InterestTest").containsEntry("full_suite", false);

        upload(selection, HEAD, 1, RESULTS);

        assertThat(shadow(selection, ShadowSelectors.B2)).containsEntry("scored", true)
            .containsEntry("failing_classes", 1).containsEntry("caught", 1).containsEntry("missed", "")
            .containsEntry("classes_run", 2).containsEntry("classes_selected", 1)
            .containsEntry("selected_ms", 840L).containsEntry("total_ms", 1000L);
        assertThat(jdbc.queryForMap("""
                SELECT evaluated_runs, runs_with_failures, runs_with_a_miss, time_share
                FROM shadow_summary WHERE selector = 'B2_static'""").toString())
            .isEqualTo("{evaluated_runs=1, runs_with_failures=1, runs_with_a_miss=0, time_share=0.8400}");

        // The trial export views (trial/export.sh) see the same run.
        assertThat(jdbc.queryForMap("""
                SELECT repository, run_kind, failed_tests, test_classes, failing_classes, analysis_status,
                       layer0_reasons, impacted_tests, analysis_attempts FROM trial_runs""").toString())
            .isEqualTo("{repository=demo-org/bank, run_kind=FULL, failed_tests=1, test_classes=2, "
                       + "failing_classes=1, analysis_status=DONE, layer0_reasons=, impacted_tests=1, "
                       + "analysis_attempts=1}");
        assertThat(jdbc.queryForList("""
                SELECT selector || ':' || picked || ':' || caught || '/' || failing_classes || ':' || total_ms
                FROM trial_shadow ORDER BY selector""", String.class))
            .containsExactly("B2_B3_history:1:1/1:1000", "B2_static:1:1/1:1000");

        // Posted in the background (other tests' check runs may still arrive): wait up to 10 s.
        String expected = "`B2_static` would have run 1 of 2 test classes (84% of the test time) "
                          + "and caught 1 of 1 failing classes.";
        boolean posted = false;
        for (int i = 0; i < 100 && !posted; i++) {
            posted = GITHUB.requests().stream().anyMatch(r -> r.path().endsWith("/check-runs")
                && r.body().contains("Shadow mode") && r.body().contains(expected));
            Thread.sleep(100);
        }
        assertThat(posted).as("check run with the shadow line").isTrue();
    }

    @Test
    void resultsArrivingFirstAreScoredWhenTheAnalysisFinishes() throws Exception {
        long selection = select(HEAD, 1);
        upload(selection, HEAD, 1, RESULTS);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM shadow_selections", Long.class)).isZero();

        worker.runPending(5);

        assertThat(shadow(selection, ShadowSelectors.B2)).containsEntry("scored", true).containsEntry("caught", 1);
    }

    @Test
    void historyOnlyUsesResultsStoredBeforeTheRunAsked() throws Exception {
        String accountFails = RESULTS.replace("\"failures\":1", "\"failures\":0")
            .replace("\"tests\":2,\"failures\":0", "\"tests\":2,\"failures\":1");
        long earlier = select(HEAD, 10);
        long before = select(HEAD, 11);         // asks before run 10's results exist
        upload(earlier, HEAD, 10, accountFails); // AccountTest failed in a full run
        long after = select(HEAD, 12);           // asks after

        worker.runPending(10);

        assertThat(shadow(before, ShadowSelectors.B2_B3)).containsEntry("tests", "com.bank.InterestTest");
        assertThat(shadow(after, ShadowSelectors.B2_B3))
            .containsEntry("tests", "com.bank.AccountTest,com.bank.InterestTest");
        assertThat(shadow(after, ShadowSelectors.B2)).containsEntry("tests", "com.bank.InterestTest");
        // One commit, three runs: analysed once (base + head downloaded once each).
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_analyses", Long.class)).isEqualTo(1);
        assertThat(downloads()).isEqualTo(2);
    }

    @Test
    void aBuildFileChangeMeansEverySelectorWouldRunEverything() throws Exception {
        Map<String, String> head = BankProject.head();
        head.put("pom.xml", "<project><version>2</version></project>\n");
        GITHUB.archives.put(HEAD, BankProject.zip(head));
        long selection = select(HEAD, 1);

        worker.runPending(5);
        upload(selection, HEAD, 1, RESULTS);

        assertThat(jdbc.queryForObject("SELECT array_to_string(full_suite_reasons, ';') FROM change_analyses",
                                       String.class)).isEqualTo("build file changed: pom.xml");
        assertThat(shadow(selection, ShadowSelectors.B2)).containsEntry("full_suite", true)
            .containsEntry("caught", 1).containsEntry("selected_ms", 1000L);
    }

    @Test
    void aFirstCommitHasNothingToCompareWith() throws Exception {
        GITHUB.parents.clear();
        long selection = select(HEAD, 1);

        worker.runPending(5);

        assertThat(jdbc.queryForObject("SELECT status FROM change_analyses", String.class)).isEqualTo("NO_BASE");
        assertThat(shadow(selection, ShadowSelectors.B2)).containsEntry("full_suite", true);
        assertThat(downloads()).isZero();
    }

    @Test
    void anUnsafeArchiveIsGivenUpAtOnceAndMeansTheFullSuite() throws Exception {
        Map<String, byte[]> evil = new LinkedHashMap<>();
        evil.put("demo-org-bank-c/", null);
        evil.put("demo-org-bank-c/../../etc/passwd", "x".getBytes());
        GITHUB.archives.put(HEAD, ArchiveSnapshotTest.zip(evil));
        long selection = select(HEAD, 1);

        worker.runPending(5);

        assertThat(jdbc.queryForMap("SELECT status, last_error FROM jobs").get("status")).isEqualTo("FAILED");
        var analysis = jdbc.queryForMap("SELECT status, error FROM change_analyses");
        assertThat(analysis.get("status")).isEqualTo("FAILED");
        assertThat((String) analysis.get("error")).startsWith("archive refused:");
        assertThat(shadow(selection, ShadowSelectors.B2)).containsEntry("full_suite", true);
    }

    @Test
    void aDisabledRepositoryIsNotAnalysed() throws Exception {
        jdbc.update("UPDATE repositories SET enabled = FALSE");
        select(HEAD, 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM jobs", Long.class)).isZero();
        assertThat(List.of(worker.runPending(5))).containsExactly(0);
    }

    private static FakeGitHub start() {
        try {
            return new FakeGitHub();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
