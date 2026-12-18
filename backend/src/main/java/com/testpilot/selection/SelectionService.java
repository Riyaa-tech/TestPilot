package com.testpilot.selection;

import com.testpilot.github.ActionsOidc;
import com.testpilot.github.GitHubAppClient;
import com.testpilot.jobs.JobQueue;
import com.testpilot.shadow.ShadowAnalysisJob;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Answers "which tests should this workflow run execute?".
 *
 * <p>Everything that identifies the caller (repository, commit, run) is read from the verified
 * OIDC token, never from the request body. Example: a workflow in {@code alice/shop} can't ask
 * about, or later upload results for, {@code bob/bank}: GitHub signs the repository id into
 * the token.
 */
@Service
public class SelectionService {

    /** The stored answer for one workflow run attempt. */
    public record Selection(long id, long repositoryId, String decision, String reason,
                            String message, List<String> tests, String policyVersion) {
    }

    /** The token's repository isn't connected to TestPilot (or its installation is suspended). */
    public static class NotInstalledException extends RuntimeException {
        NotInstalledException() {
            super("repository not installed");
        }
    }

    private final JdbcClient jdbc;
    private final JobQueue jobs;
    private final GitHubAppClient github;

    public SelectionService(JdbcClient jdbc, JobQueue jobs, GitHubAppClient github) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.github = github;
    }

    @Transactional
    public Selection select(Jwt token) {
        long githubRepoId = Long.parseLong(token.getClaimAsString(ActionsOidc.REPOSITORY_ID));
        long runId = Long.parseLong(token.getClaimAsString(ActionsOidc.RUN_ID));
        int attempt = parseAttempt(token.getClaimAsString(ActionsOidc.RUN_ATTEMPT));
        String sha = token.getClaimAsString(ActionsOidc.SHA);

        var repo = jdbc.sql("""
                SELECT r.id, r.enabled FROM repositories r
                JOIN installations i ON i.id = r.installation_id
                WHERE r.github_repo_id = :g AND i.suspended_at IS NULL""")
            .param("g", githubRepoId)
            .query((rs, n) -> new long[] {rs.getLong("id"), rs.getBoolean("enabled") ? 1 : 0})
            .optional().orElseThrow(NotInstalledException::new);
        long repoId = repo[0];

        Optional<Selection> existing = find(repoId, runId, attempt);
        if (existing.isPresent()) {
            return existing.get();
        }

        // Pull model: the commit may be new to us if its webhook was lost or is still on its way.
        long commitId = jdbc.sql("""
                INSERT INTO commits (repository_id, sha, branch) VALUES (:repo, :sha, :branch)
                ON CONFLICT (repository_id, sha) DO UPDATE SET branch = COALESCE(commits.branch, EXCLUDED.branch)
                RETURNING id""")
            .param("repo", repoId).param("sha", sha)
            .param("branch", branchOf(token.getClaimAsString(ActionsOidc.REF)))
            .query(Long.class).single();

        long fullRuns = jdbc.sql("""
                SELECT count(*) FROM test_runs t JOIN selections s ON s.id = t.selection_id
                WHERE s.repository_id = :repo AND t.run_kind = 'FULL'""")
            .param("repo", repoId).query(Long.class).single();
        SelectionPolicy.Result result = SelectionPolicy.decide(repo[1] == 1, fullRuns);

        // Two requests from the same run attempt at once: one insert wins, both read it back.
        jdbc.sql("""
                INSERT INTO selections (repository_id, commit_id, run_id, run_attempt, event_name,
                                        policy_version, decision, reason, reason_text, selected_tests)
                VALUES (:repo, :commit, :run, :attempt, :event, :policy, :decision, :reason, :text,
                        :tests)
                ON CONFLICT (repository_id, run_id, run_attempt) DO NOTHING
                RETURNING id""")
            .param("repo", repoId).param("commit", commitId).param("run", runId)
            .param("attempt", attempt)
            .param("event", token.getClaimAsString(ActionsOidc.EVENT_NAME))
            .param("policy", SelectionPolicy.VERSION).param("decision", result.decision().name())
            .param("reason", result.reason()).param("text", result.message())
            .param("tests", result.tests().toArray(String[]::new))
            .query(Long.class).optional()
            // Shadow mode: in the same transaction, so a stored selection always gets its job.
            .filter(id -> repo[1] == 1 && github.isEnabled())
            .ifPresent(id -> jobs.enqueue(ShadowAnalysisJob.TYPE, ShadowAnalysisJob.payload(id),
                                          ShadowAnalysisJob.dedupeKey(id)));
        return find(repoId, runId, attempt).orElseThrow();
    }

    private Optional<Selection> find(long repoId, long runId, int attempt) {
        return jdbc.sql("""
                SELECT id, repository_id, decision, reason, reason_text, selected_tests, policy_version
                FROM selections WHERE repository_id = :repo AND run_id = :run AND run_attempt = :attempt""")
            .param("repo", repoId).param("run", runId).param("attempt", attempt)
            .query((rs, n) -> new Selection(rs.getLong("id"), rs.getLong("repository_id"),
                    rs.getString("decision"), rs.getString("reason"), rs.getString("reason_text"),
                    List.of((String[]) rs.getArray("selected_tests").getArray()),
                    rs.getString("policy_version")))
            .optional();
    }

    private static int parseAttempt(String attempt) {
        return attempt != null && attempt.matches("\\d{1,6}") ? Integer.parseInt(attempt) : 1;
    }

    private static String branchOf(String ref) {
        return ref != null && ref.startsWith("refs/heads/") ? ref.substring("refs/heads/".length()) : null;
    }
}
