package com.testpilot.results;

import com.testpilot.github.ActionsOidc;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores uploaded test results.
 *
 * <p>An upload is accepted only from the workflow run that received the selection: the
 * selection must belong to the token's repository <b>and</b> run. Uploads are idempotent: the
 * first one is kept, repeats (e.g. the Action retrying after a timeout) change nothing.
 */
@Service
public class ResultsService {

    public enum Status { STORED, DUPLICATE, NOT_FOUND }

    /** Result of an upload, with what the Check Run summary needs. */
    public record Stored(Status status, long selectionId, long testRunId) {
    }

    private final JdbcClient jdbc;

    public ResultsService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Stored store(Jwt token, long selectionId, ResultsUpload upload) {
        Optional<Long> repoId = jdbc.sql("""
                SELECT s.repository_id FROM selections s
                JOIN repositories r ON r.id = s.repository_id
                WHERE s.id = :sel AND r.github_repo_id = :repo AND s.run_id = :run""")
            .param("sel", selectionId)
            .param("repo", Long.parseLong(token.getClaimAsString(ActionsOidc.REPOSITORY_ID)))
            .param("run", Long.parseLong(token.getClaimAsString(ActionsOidc.RUN_ID)))
            .query(Long.class).optional();
        if (repoId.isEmpty()) {
            return new Stored(Status.NOT_FOUND, selectionId, 0);
        }

        List<ResultsUpload.ClassResult> classes = upload.classes();
        long tests = 0;
        long failures = 0;
        long errors = 0;
        long skipped = 0;
        long time = 0;
        for (ResultsUpload.ClassResult c : classes) {
            tests += c.tests();
            failures += c.failures();
            errors += c.errors();
            skipped += c.skipped();
            time += c.timeMs();
        }
        Optional<Long> runId = jdbc.sql("""
                INSERT INTO test_runs (selection_id, run_kind, tests, failures, errors, skipped, duration_ms)
                VALUES (:sel, :kind, :tests, :failures, :errors, :skipped, :time)
                ON CONFLICT (selection_id) DO NOTHING RETURNING id""")
            .param("sel", selectionId).param("kind", upload.runKind())
            .param("tests", (int) Math.min(tests, Integer.MAX_VALUE))
            .param("failures", (int) Math.min(failures, Integer.MAX_VALUE))
            .param("errors", (int) Math.min(errors, Integer.MAX_VALUE))
            .param("skipped", (int) Math.min(skipped, Integer.MAX_VALUE))
            .param("time", time).query(Long.class).optional();
        if (runId.isEmpty()) {
            return new Stored(Status.DUPLICATE, selectionId, 0);
        }

        // Set-based inserts (one statement each), so 20,000 classes don't mean 40,000 round trips.
        String[] names = classes.stream().map(ResultsUpload.ClassResult::name).toArray(String[]::new);
        jdbc.sql("""
                INSERT INTO test_cases (repository_id, class_name)
                SELECT :repo, unnest(:names::text[]) ON CONFLICT (repository_id, class_name) DO NOTHING""")
            .param("repo", repoId.get()).param("names", names).update();
        jdbc.sql("""
                INSERT INTO test_results (test_run_id, test_case_id, outcome, tests, failed_tests, duration_ms)
                SELECT :run, tc.id, r.outcome, r.tests, r.failed, r.time
                FROM unnest(:names::text[], :outcomes::text[], :tests::int[], :failed::int[], :times::bigint[])
                     AS r(name, outcome, tests, failed, time)
                JOIN test_cases tc ON tc.repository_id = :repo AND tc.class_name = r.name""")
            .param("run", runId.get()).param("repo", repoId.get()).param("names", names)
            .param("outcomes", classes.stream().map(ResultsUpload.ClassResult::outcome)
                    .toArray(String[]::new))
            .param("tests", classes.stream().map(c -> (int) c.tests()).toArray(Integer[]::new))
            .param("failed", classes.stream().map(c -> (int) (c.failures() + c.errors()))
                    .toArray(Integer[]::new))
            .param("times", classes.stream().map(ResultsUpload.ClassResult::timeMs)
                    .toArray(Long[]::new))
            .update();
        return new Stored(Status.STORED, selectionId, runId.get());
    }
}
