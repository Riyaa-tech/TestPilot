package com.testpilot.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.testpilot.TestcontainersConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.junit.jupiter.api.AfterAll;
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

/** The whole loop: selection → results upload → check run on (fake) GitHub. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TestTokens.class})
class CheckRunIntegrationTest {

    static final FakeGitHub GITHUB = start();
    static final String SHA = "c".repeat(40);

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

    @AfterAll
    static void stop() {
        GITHUB.close();
    }

    @Test
    void uploadedResultsAppearAsACheckRunOnTheCommit() throws Exception {
        jdbc.update("TRUNCATE installations, repositories, commits, webhook_deliveries, selections, "
                    + "test_cases RESTART IDENTITY CASCADE");
        long inst = jdbc.queryForObject("INSERT INTO installations (github_installation_id, account_login) "
                                        + "VALUES (77, 'demo-org') RETURNING id", Long.class);
        jdbc.update("INSERT INTO repositories (installation_id, github_repo_id, full_name) "
                    + "VALUES (?, 500, 'demo-org/bank')", inst);
        String token = TestTokens.token(500, SHA, 42, c -> { });

        String answer = mvc.perform(post("/api/v1/selections").header("Authorization", "Bearer " + token))
            .andReturn().getResponse().getContentAsString();
        long selectionId = ((Number) JsonPath.read(answer, "$.selectionId")).longValue();
        mvc.perform(post("/api/v1/runs/" + selectionId + "/results")
                .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"runKind":"FULL","classes":[
                      {"name":"com.bank.InterestTest","tests":12,"failures":1,"errors":0,"skipped":0,"timeMs":840}]}"""))
            .andExpect(status().isCreated());

        // Posted in the background: wait up to 10 s.
        FakeGitHub.Request checkRun = null;
        for (int i = 0; i < 100 && checkRun == null; i++) {
            checkRun = GITHUB.requests().stream().filter(r -> r.path().endsWith("/check-runs"))
                .findFirst().orElse(null);
            Thread.sleep(100);
        }
        assertThat(checkRun).isNotNull();
        assertThat(checkRun.path()).isEqualTo("/repos/demo-org/bank/check-runs");
        assertThat(checkRun.body()).contains("\"head_sha\":\"" + SHA + "\"")
            .contains("\"conclusion\":\"neutral\"")
            .contains("All tests ran: 1 of 12 tests failed")
            .contains("learning this repository");
    }

    private static FakeGitHub start() {
        try {
            return new FakeGitHub();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
