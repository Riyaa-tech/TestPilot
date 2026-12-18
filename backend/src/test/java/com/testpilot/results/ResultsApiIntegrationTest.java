package com.testpilot.results;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.testpilot.TestcontainersConfig;
import com.testpilot.github.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TestTokens.class})
class ResultsApiIntegrationTest {

    static final long REPO = 500;
    static final long OTHER_REPO = 600;
    static final String SHA = "a".repeat(40);
    static final long RUN = 1001;

    static final String RESULTS = """
        {"runKind":"FULL","classes":[
          {"name":"com.bank.InterestTest","tests":12,"failures":1,"errors":0,"skipped":0,"timeMs":840},
          {"name":"com.bank.AccountTest","tests":5,"failures":0,"errors":0,"skipped":0,"timeMs":120},
          {"name":"com.bank.LegacyTest","tests":2,"failures":0,"errors":0,"skipped":2,"timeMs":0}]}""";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private long selectionId;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.update("TRUNCATE installations, repositories, commits, webhook_deliveries, selections, "
                    + "test_cases RESTART IDENTITY CASCADE");
        long inst = jdbc.queryForObject("INSERT INTO installations (github_installation_id, account_login) "
                                        + "VALUES (77, 'demo-org') RETURNING id", Long.class);
        jdbc.update("INSERT INTO repositories (installation_id, github_repo_id, full_name) VALUES "
                    + "(?, ?, 'demo-org/bank'), (?, ?, 'demo-org/shop')", inst, REPO, inst, OTHER_REPO);
        String answer = mvc.perform(post("/api/v1/selections").header("Authorization",
                "Bearer " + TestTokens.token(REPO, SHA, RUN, c -> { })))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        selectionId = ((Number) JsonPath.read(answer, "$.selectionId")).longValue();
    }

    private ResultActions upload(long selection, String token, String body) throws Exception {
        return mvc.perform(post("/api/v1/runs/" + selection + "/results")
            .header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String ownToken() {
        return TestTokens.token(REPO, SHA, RUN, c -> { });
    }

    @Test
    void storesOneRowPerTestClassWithItsOutcome() throws Exception {
        upload(selectionId, ownToken(), RESULTS).andExpect(status().isCreated());

        var run = jdbc.queryForMap("SELECT run_kind, tests, failures, skipped, duration_ms FROM test_runs");
        assertThat(run).containsEntry("run_kind", "FULL").containsEntry("tests", 19)
            .containsEntry("failures", 1).containsEntry("skipped", 2).containsEntry("duration_ms", 960L);
        assertThat(jdbc.queryForList("""
                SELECT tc.class_name || '=' || r.outcome FROM test_results r
                JOIN test_cases tc ON tc.id = r.test_case_id ORDER BY 1""", String.class))
            .containsExactly("com.bank.AccountTest=PASSED", "com.bank.InterestTest=FAILED",
                             "com.bank.LegacyTest=SKIPPED");
    }

    @Test
    void aRepeatedUploadChangesNothing() throws Exception {
        upload(selectionId, ownToken(), RESULTS).andExpect(status().isCreated());
        upload(selectionId, ownToken(), RESULTS.replace("\"failures\":1", "\"failures\":0"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("duplicate"));

        assertThat(jdbc.queryForObject("SELECT failures FROM test_runs", Integer.class)).isEqualTo(1);
    }

    @Test
    void onlyTheRunThatReceivedTheSelectionMayUploadForIt() throws Exception {
        // Another repository's workflow, guessing our selection id.
        upload(selectionId, TestTokens.token(OTHER_REPO, SHA, RUN, c -> { }), RESULTS)
            .andExpect(status().isNotFound());
        // Same repository, but a different workflow run.
        upload(selectionId, TestTokens.token(REPO, SHA, RUN + 1, c -> { }), RESULTS)
            .andExpect(status().isNotFound());
        upload(selectionId + 999, ownToken(), RESULTS).andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM test_runs", Integer.class)).isZero();
    }

    @Test
    void invalidUploadsAreRejectedWithTheirProblems() throws Exception {
        upload(selectionId, ownToken(), "{\"runKind\":\"SOME\",\"classes\":[]}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.problems[0]").value("runKind must be FULL or SELECTED"));
        upload(selectionId, ownToken(), """
            {"runKind":"FULL","classes":[{"name":"x; DROP TABLE","tests":1,"failures":0,"errors":0,"skipped":0,"timeMs":1}]}""")
            .andExpect(status().isBadRequest());
        upload(selectionId, ownToken(), """
            {"runKind":"FULL","classes":[{"name":"a.B","tests":1,"failures":2,"errors":0,"skipped":0,"timeMs":1}]}""")
            .andExpect(jsonPath("$.problems[0]").value("classes[0]: inconsistent counts"));
        upload(selectionId, ownToken(), "{\"runKind\":\"FULL\",\"classes\":[],\"extra\":1}")
            .andExpect(status().isBadRequest());
        upload(selectionId, ownToken(), "<?xml version=\"1.0\"?><testsuite/>")
            .andExpect(status().isBadRequest());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM test_runs", Integer.class)).isZero();
    }

    @Test
    void oversizedUploadsAreRejected() throws Exception {
        String big = "{\"runKind\":\"FULL\",\"classes\":[],\"pad\":\"" + "x".repeat(ResultsController.MAX_BYTES) + "\"}";
        upload(selectionId, ownToken(), big).andExpect(status().isPayloadTooLarge());
    }

    @Test
    void uploadingRequiresAToken() throws Exception {
        mvc.perform(post("/api/v1/runs/" + selectionId + "/results")
                .contentType(MediaType.APPLICATION_JSON).content(RESULTS))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void fullRunsCountTowardsLeavingTheLearningPhase() throws Exception {
        upload(selectionId, ownToken(), RESULTS).andExpect(status().isCreated());

        mvc.perform(post("/api/v1/selections").header("Authorization",
                "Bearer " + TestTokens.token(REPO, SHA, RUN + 1, c -> { })))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("1 of 20")));
    }
}
