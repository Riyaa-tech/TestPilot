package com.testpilot.dashboard;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testpilot.TestcontainersConfig;
import java.util.List;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OAuth2LoginRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "testpilot.jobs.scheduler-enabled=false")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class DashboardApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private long bank;
    private long payroll;
    private long bankRun;
    private long payrollRun;

    /** Asha (GitHub id 9001), signed in. */
    private static OAuth2LoginRequestPostProcessor asha() {
        return oauth2Login().oauth2User(new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("OAUTH2_USER")),
            Map.of("id", 9001, "login", "asha"), "id"));
    }

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE installations, repositories, users, commits, selections, test_cases, jobs "
                    + "RESTART IDENTITY CASCADE");
        long inst = jdbc.queryForObject("INSERT INTO installations (github_installation_id, account_login) "
                                        + "VALUES (77, 'demo-org') RETURNING id", Long.class);
        bank = jdbc.queryForObject("INSERT INTO repositories (installation_id, github_repo_id, full_name) "
                                   + "VALUES (?, 500, 'demo-org/bank') RETURNING id", Long.class, inst);
        payroll = jdbc.queryForObject("INSERT INTO repositories (installation_id, github_repo_id, full_name) "
                                      + "VALUES (?, 600, 'demo-org/payroll') RETURNING id", Long.class, inst);
        long user = jdbc.queryForObject("INSERT INTO users (github_id, login) VALUES (9001, 'asha') RETURNING id",
                                        Long.class);
        jdbc.update("INSERT INTO user_repo_access (user_id, repository_id, role) VALUES (?, ?, 'VIEWER')", user, bank);

        bankRun = run(bank, "a", 1);
        payrollRun = run(payroll, "b", 1);
        // bank's run: full results, an analysis and a scored shadow selection.
        long testRun = jdbc.queryForObject("""
                INSERT INTO test_runs (selection_id, run_kind, tests, failures, errors, skipped, duration_ms)
                VALUES (?, 'FULL', 5, 1, 0, 0, 1000) RETURNING id""", Long.class, bankRun);
        long interest = jdbc.queryForObject("INSERT INTO test_cases (repository_id, class_name) "
                                            + "VALUES (?, 'com.bank.InterestTest') RETURNING id", Long.class, bank);
        long account = jdbc.queryForObject("INSERT INTO test_cases (repository_id, class_name) "
                                           + "VALUES (?, 'com.bank.AccountTest') RETURNING id", Long.class, bank);
        jdbc.update("""
                INSERT INTO test_results (test_run_id, test_case_id, outcome, tests, failed_tests, duration_ms)
                VALUES (?, ?, 'FAILED', 3, 1, 840), (?, ?, 'PASSED', 2, 0, 160)""",
                    testRun, interest, testRun, account);
        jdbc.update("""
                INSERT INTO change_analyses (commit_id, base_sha, status, analyzer_version, categories,
                                             files_changed, impacted_tests, test_classes_found)
                SELECT commit_id, ?, 'DONE', 'm9-static-1', '{METHOD_BODY}', 1, '{com.bank.InterestTest}', 2
                FROM selections WHERE id = ?""", "f".repeat(40), bankRun);
        jdbc.update("""
                INSERT INTO shadow_selections (selection_id, selector, full_suite, selected_tests, evaluated_at,
                    failing_classes, caught, missed_tests, classes_run, classes_selected, selected_ms, total_ms)
                VALUES (?, 'B2_static', FALSE, '{com.bank.InterestTest}', now(), 1, 1, '{}', 2, 1, 840, 1000)""",
                    bankRun);
        jdbc.update("""
                INSERT INTO shadow_selections (selection_id, selector, full_suite, selected_tests, details)
                VALUES (?, 'P_shadow', FALSE, '{com.bank.InterestTest}', CAST(? AS jsonb))""", bankRun, """
                {"modelVersion":"p-tcpci-v1","decision":"SELECTIVE","reason":"risk budget",
                 "tests":[{"test":"com.bank.InterestTest","probability":0.4,"selected":true,
                           "reasons":["reaches changed code (distance 1)"]}]}""");
    }

    private long run(long repo, String shaChar, long runId) {
        long commit = jdbc.queryForObject("""
                INSERT INTO commits (repository_id, sha, branch) VALUES (?, ?, 'main')
                ON CONFLICT (repository_id, sha) DO UPDATE SET branch = 'main' RETURNING id""",
                Long.class, repo, shaChar.repeat(40));
        return jdbc.queryForObject("""
                INSERT INTO selections (repository_id, commit_id, run_id, run_attempt, event_name,
                    policy_version, decision, reason, reason_text)
                VALUES (?, ?, ?, 1, 'push', 'm8-full-1', 'FULL', 'learning', 'Learning.') RETURNING id""",
                Long.class, repo, commit, runId);
    }

    @Test
    void listsOnlyTheRepositoriesThePersonMaySee() throws Exception {
        mvc.perform(get("/api/v1/dashboard/repositories").with(asha()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].fullName").value("demo-org/bank"))
            .andExpect(jsonPath("$[0].role").value("VIEWER"))
            .andExpect(jsonPath("$[0].stage").value("learning"))
            .andExpect(jsonPath("$[0].fullRuns").value(1))
            .andExpect(jsonPath("$[0].fullRunsNeeded").value(20))
            .andExpect(jsonPath("$[0].lastRunAt").value(Matchers.matchesPattern("\\d{4}-\\d\\d-\\d\\dT.*Z")));
    }

    @Test
    void showsTheShadowSummaryAndRunsOfARepository() throws Exception {
        mvc.perform(get("/api/v1/dashboard/repositories/" + bank).with(asha()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.repository.fullName").value("demo-org/bank"))
            .andExpect(jsonPath("$.shadowSummary[0].selector").value("B2_static"))
            .andExpect(jsonPath("$.shadowSummary[0].evaluatedRuns").value(1))
            .andExpect(jsonPath("$.shadowSummary[0].timeShare").value(0.84))
            .andExpect(jsonPath("$.runs[0].id").value(bankRun))
            .andExpect(jsonPath("$.runs[0].sha").value("a".repeat(40)))
            .andExpect(jsonPath("$.runs[0].result.failed").value(1))
            .andExpect(jsonPath("$.runs[0].analysisStatus").value("DONE"))
            .andExpect(jsonPath("$.runs[0].shadow[0].caught").value(1))
            .andExpect(jsonPath("$.nextBefore").doesNotExist());
    }

    @Test
    void showsTheDetailsOfOneRun() throws Exception {
        mvc.perform(get("/api/v1/dashboard/runs/" + bankRun).with(asha()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.reasonText").value("Learning."))
            .andExpect(jsonPath("$.analysis.baseSha").value("f".repeat(40)))
            .andExpect(jsonPath("$.analysis.impactedTests[0]").value("com.bank.InterestTest"))
            .andExpect(jsonPath("$.shadow[0].selectedTests[0]").value("com.bank.InterestTest"))
            .andExpect(jsonPath("$.shadow[0].model").doesNotExist())
            // Policy P (shadow): decision, and each test's risk with its reasons.
            .andExpect(jsonPath("$.shadow[1].score.selector").value("P_shadow"))
            .andExpect(jsonPath("$.shadow[1].model.decision").value("SELECTIVE"))
            .andExpect(jsonPath("$.shadow[1].model.testsScored").value(1))
            .andExpect(jsonPath("$.shadow[1].model.tests[0].probability").value(0.4))
            .andExpect(jsonPath("$.shadow[1].model.tests[0].reasons[0]")
                .value("reaches changed code (distance 1)"))
            // Failed classes first.
            .andExpect(jsonPath("$.classes[0].className").value("com.bank.InterestTest"))
            .andExpect(jsonPath("$.classes[0].outcome").value("FAILED"))
            .andExpect(jsonPath("$.classes[1].className").value("com.bank.AccountTest"));
    }

    @Test
    void anotherRepositoryLooksExactlyLikeOneThatDoesNotExist() throws Exception {
        mvc.perform(get("/api/v1/dashboard/repositories/" + payroll).with(asha())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/dashboard/runs/" + payrollRun).with(asha())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/dashboard/repositories/999999").with(asha())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/dashboard/runs/999999").with(asha())).andExpect(status().isNotFound());
    }

    @Test
    void aSuspendedInstallationHidesItsRepositories() throws Exception {
        jdbc.update("UPDATE installations SET suspended_at = now()");
        mvc.perform(get("/api/v1/dashboard/repositories").with(asha()))
            .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/dashboard/runs/" + bankRun).with(asha())).andExpect(status().isNotFound());
    }

    @Test
    void runsComeInPagesOfFifty() throws Exception {
        for (int i = 2; i <= 55; i++) {
            run(bank, "c", i);
        }
        String first = mvc.perform(get("/api/v1/dashboard/repositories/" + bank).with(asha()))
            .andExpect(jsonPath("$.runs.length()").value(50))
            .andExpect(jsonPath("$.nextBefore").isNumber())
            .andReturn().getResponse().getContentAsString();
        long next = ((Number) com.jayway.jsonpath.JsonPath.read(first, "$.nextBefore")).longValue();

        mvc.perform(get("/api/v1/dashboard/repositories/" + bank).param("before", String.valueOf(next)).with(asha()))
            .andExpect(jsonPath("$.runs.length()").value(5))
            .andExpect(jsonPath("$.runs[4].id").value(bankRun))
            .andExpect(jsonPath("$.nextBefore").doesNotExist());
    }

    @Test
    void nothingCanBeChanged() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/dashboard/runs/" + bankRun).with(asha())
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
            .andExpect(status().isForbidden());
    }
}
