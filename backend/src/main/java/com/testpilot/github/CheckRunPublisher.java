package com.testpilot.github;

import com.testpilot.results.ResultsController.ResultsStored;
import com.testpilot.shadow.ShadowEvaluator;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Async;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Posts a "TestPilot" check run on the commit once its test results are stored.
 *
 * <p>Runs in the background: the Action gets its answer at once, and a GitHub API problem
 * can never lose the uploaded results. The check is informational. If tests failed, the
 * workflow's own test step already fails the build, so TestPilot reports "neutral" instead of
 * adding a second red cross.
 */
@Component
public class CheckRunPublisher {

    private static final Logger log = LoggerFactory.getLogger(CheckRunPublisher.class);

    private final GitHubAppClient github;
    private final JdbcClient jdbc;
    private final ShadowEvaluator shadow;

    public CheckRunPublisher(GitHubAppClient github, JdbcClient jdbc, ShadowEvaluator shadow) {
        this.github = github;
        this.jdbc = jdbc;
        this.shadow = shadow;
    }

    @Async
    @EventListener
    public void onResultsStored(ResultsStored event) {
        if (!github.isEnabled()) {
            return;
        }
        try {
            Map<String, Object> row = jdbc.sql("""
                    SELECT i.github_installation_id, r.github_repo_id, r.full_name, c.sha,
                           s.decision, s.reason_text, t.run_kind, t.tests, t.failures, t.errors,
                           t.skipped, t.duration_ms,
                           (SELECT count(*) FROM test_results x WHERE x.test_run_id = t.id) AS classes
                    FROM test_runs t
                    JOIN selections s ON s.id = t.selection_id
                    JOIN commits c ON c.id = s.commit_id
                    JOIN repositories r ON r.id = s.repository_id
                    JOIN installations i ON i.id = r.installation_id
                    WHERE t.id = :run""")
                .param("run", event.testRunId()).query().singleRow();
            long failed = num(row, "failures") + num(row, "errors");
            shadow.evaluateIfReady(event.selectionId()); // harmless if already scored
            List<String> shadowLines = shadow.describe(event.selectionId());
            github.createCheckRun(num(row, "github_installation_id"), num(row, "github_repo_id"),
                    (String) row.get("full_name"), ((String) row.get("sha")).trim(),
                    failed > 0 ? "neutral" : "success", title(row, failed), summary(row, failed, shadowLines));
        } catch (RuntimeException e) {
            // Logged without request details: they could contain a token.
            log.warn("Could not post the TestPilot check run for test run {}: {}",
                     event.testRunId(), e.getClass().getSimpleName());
        }
    }

    static String title(Map<String, Object> row, long failed) {
        String scope = "FULL".equals(row.get("run_kind")) ? "All tests ran" : "Selected tests ran";
        return failed > 0 ? "%s: %d of %d tests failed".formatted(scope, failed, num(row, "tests"))
                          : "%s: %d tests passed".formatted(scope, num(row, "tests"));
    }

    static String summary(Map<String, Object> row, long failed, List<String> shadowLines) {
        String text = """
            **Decision:** %s. %s

            | Test classes | Tests | Failed | Skipped | Test time |
            |---:|---:|---:|---:|---:|
            | %d | %d | %d | %d | %.1f s |
            """.formatted(row.get("decision"), row.get("reason_text"), num(row, "classes"),
                          num(row, "tests"), failed, num(row, "skipped"),
                          num(row, "duration_ms") / 1000.0);
        if (shadowLines.isEmpty()) {
            return text;
        }
        // Shadow mode: what TestPilot's selectors would have done. Nothing was skipped.
        return text + "\n**Shadow mode** (for evaluation only; every test still ran):\n\n"
            + String.join("\n", shadowLines.stream().map(l -> "- " + l).toList()) + "\n";
    }

    private static long num(Map<String, Object> row, String column) {
        return ((Number) row.get(column)).longValue();
    }
}
