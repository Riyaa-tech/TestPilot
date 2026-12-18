package com.testpilot.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.testpilot.TestcontainersConfig;
import com.testpilot.github.TestTokens;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TestTokens.class})
class SelectionApiIntegrationTest {

    static final long REPO = 500;
    static final String SHA = "a".repeat(40);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private long repoId;

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE installations, repositories, commits, webhook_deliveries, selections, "
                    + "test_cases RESTART IDENTITY CASCADE");
        long inst = jdbc.queryForObject("INSERT INTO installations (github_installation_id, account_login) "
                                        + "VALUES (77, 'demo-org') RETURNING id", Long.class);
        repoId = jdbc.queryForObject("INSERT INTO repositories (installation_id, github_repo_id, full_name) "
                                     + "VALUES (?, ?, 'demo-org/bank') RETURNING id", Long.class, inst, REPO);
    }

    private ResultActions ask(String token) throws Exception {
        var request = post("/api/v1/selections");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request);
    }

    private String valid(long runId) {
        return TestTokens.token(REPO, SHA, runId, c -> { });
    }

    @Test
    void aNewRepositoryGetsTheFullSuiteWhileLearning() throws Exception {
        ask(valid(1001)).andExpect(status().isOk())
            .andExpect(jsonPath("$.decision").value("FULL"))
            .andExpect(jsonPath("$.reason").value("learning"))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("0 of 20")))
            .andExpect(jsonPath("$.tests").isEmpty());

        // The commit was unknown (no webhook yet): the request itself registers it (pull model).
        assertThat(jdbc.queryForObject("SELECT sha FROM commits", String.class)).isEqualTo(SHA);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM selections", Integer.class)).isEqualTo(1);
    }

    @Test
    void askingTwiceInOneRunAttemptGivesTheSameAnswer() throws Exception {
        String first = ask(valid(1001)).andReturn().getResponse().getContentAsString();
        String second = ask(valid(1001)).andReturn().getResponse().getContentAsString();
        String retry = ask(TestTokens.token(REPO, SHA, 1001, c -> c.claim("run_attempt", "2")))
            .andReturn().getResponse().getContentAsString();

        assertThat((Integer) JsonPath.read(second, "$.selectionId"))
            .isEqualTo(JsonPath.read(first, "$.selectionId"));
        assertThat((Integer) JsonPath.read(retry, "$.selectionId"))
            .isNotEqualTo(JsonPath.read(first, "$.selectionId"));
    }

    @Test
    void afterTwentyFullRunsTheRepositoryMovesToShadowMode() throws Exception {
        long commit = jdbc.queryForObject("INSERT INTO commits (repository_id, sha) VALUES (?, ?) RETURNING id",
                                          Long.class, repoId, "b".repeat(40));
        for (int run = 0; run < SelectionPolicy.MIN_FULL_RUNS; run++) {
            long sel = jdbc.queryForObject("""
                INSERT INTO selections (repository_id, commit_id, run_id, run_attempt, policy_version,
                                        decision, reason, reason_text)
                VALUES (?, ?, ?, 1, 'x', 'FULL', 'learning', 'x') RETURNING id""",
                Long.class, repoId, commit, run);
            jdbc.update("INSERT INTO test_runs (selection_id, run_kind, tests, failures, errors, skipped, "
                        + "duration_ms) VALUES (?, 'FULL', 1, 0, 0, 0, 1)", sel);
        }

        ask(valid(1001)).andExpect(jsonPath("$.decision").value("FULL"))
            .andExpect(jsonPath("$.reason").value("shadow"));
    }

    @Test
    void aDisabledRepositoryIsToldSo() throws Exception {
        jdbc.update("UPDATE repositories SET enabled = FALSE");
        ask(valid(1001)).andExpect(jsonPath("$.reason").value("disabled"));
    }

    @Test
    void requestsWithoutAValidGitHubTokenAreRejected() throws Exception {
        Instant past = Instant.now().minusSeconds(3600);

        ask(null).andExpect(status().isUnauthorized());
        ask("not-a-token").andExpect(status().isUnauthorized());
        // Signed by someone other than GitHub.
        ask(TestTokens.sign(TestTokens.STRANGER_KEY, REPO, SHA, 1, c -> { }))
            .andExpect(status().isUnauthorized());
        // A real GitHub token, but minted for another service (e.g. a cloud provider).
        ask(TestTokens.token(REPO, SHA, 1, c -> c.audience("sts.amazonaws.com")))
            .andExpect(status().isUnauthorized());
        ask(TestTokens.token(REPO, SHA, 1, c -> c.issuer("https://evil.example")))
            .andExpect(status().isUnauthorized());
        ask(TestTokens.token(REPO, SHA, 1, c -> c.expirationTime(Date.from(past))))
            .andExpect(status().isUnauthorized());
        ask(TestTokens.token(REPO, SHA, 1, c -> c.claim("repository_id", null)))
            .andExpect(status().isUnauthorized());
        ask(TestTokens.token(REPO, "not-a-sha", 1, c -> { }))
            .andExpect(status().isUnauthorized());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM selections", Integer.class)).isZero();
    }

    @Test
    void repositoriesWithoutTheAppGetForbidden() throws Exception {
        ask(TestTokens.token(999, SHA, 1, c -> { })).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value("not_installed"));

        jdbc.update("UPDATE installations SET suspended_at = now()");
        ask(valid(1)).andExpect(status().isForbidden());
    }
}
