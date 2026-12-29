package com.testpilot.shadow;

import com.testpilot.analyzer.analysis.ChangeAnalysis;
import com.testpilot.analyzer.analysis.ChangeAnalyzer;
import com.testpilot.analyzer.analysis.ChangeCategory;
import com.testpilot.analyzer.analysis.TestClassInfo;
import com.testpilot.analyzer.analysis.TestImpact;
import com.testpilot.analyzer.cli.BatchAnalysis;
import com.testpilot.github.GitHubAppClient;
import com.testpilot.jobs.JobHandler;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The shadow-mode job for one workflow run: analyse the commit's change, record what each
 * shadow selector would have picked, and score it if the full results are already in.
 *
 * <p>Repository code is only <i>read</i> (parsed as text, in memory). It is never compiled or
 * run here. Example: commit {@code abc123} with parent {@code 999fff}: download both, compare,
 * and find that {@code InterestCalculator} changed and {@code LoanServiceTest} reaches it.
 */
@Component
public class ShadowAnalysisJob implements JobHandler {

    public static final String TYPE = "SHADOW_ANALYSIS";

    /** The selection, commit and repository a job is about. */
    record Subject(long selectionId, long repositoryId, long commitId, String sha, String parentSha,
                   long installationId, long githubRepoId, String fullName, Timestamp createdAt) {
    }

    private final JdbcClient jdbc;
    private final GitHubAppClient github;
    private final ShadowEvaluator evaluator;
    private final TransactionTemplate tx;
    private final PShadowRecorder pShadow;
    private final ObjectMapper json;

    public ShadowAnalysisJob(JdbcClient jdbc, GitHubAppClient github, ShadowEvaluator evaluator,
                             TransactionTemplate tx, PShadowRecorder pShadow, ObjectMapper json) {
        this.jdbc = jdbc;
        this.github = github;
        this.evaluator = evaluator;
        this.tx = tx;
        this.pShadow = pShadow;
        this.json = json;
    }

    @Override
    public String type() {
        return TYPE;
    }

    /** The job's payload, e.g. {"selectionId": 42}. */
    public static Map<String, Long> payload(long selectionId) {
        return Map.of("selectionId", selectionId);
    }

    public static String dedupeKey(long selectionId) {
        return TYPE + ":" + selectionId;
    }

    @Override
    public void handle(JsonNode payload) throws Exception {
        Optional<Subject> found = subject(payload.path("selectionId").asLong());
        if (found.isEmpty()) {
            return; // The repository was removed meanwhile.
        }
        Subject s = found.get();
        if (!analysed(s.commitId())) {
            analyse(s);
        }
        recordAndScore(s);
    }

    @Override
    public void gaveUp(JsonNode payload, String reason) {
        subject(payload.path("selectionId").asLong()).ifPresent(s -> {
            // Like the live policy: when the analysis can't be trusted, run everything.
            jdbc.sql("""
                    INSERT INTO change_analyses (commit_id, status, analyzer_version, full_suite_reasons, error)
                    VALUES (:commit, 'FAILED', :version, :reasons, :error)
                    ON CONFLICT (commit_id) DO NOTHING""")
                .param("commit", s.commitId()).param("version", ShadowSelectors.ANALYZER_VERSION)
                .param("reasons", new String[] {"change analysis failed"}).param("error", reason)
                .update();
            recordAndScore(s);
        });
    }

    private void analyse(Subject s) throws Exception {
        if (!github.isEnabled()) {
            throw new PermanentJobFailure("GitHub App not configured");
        }
        Optional<String> base = Optional.ofNullable(s.parentSha());
        if (base.isEmpty()) {
            base = github.parentSha(s.installationId(), s.githubRepoId(), s.fullName(), s.sha());
            base.ifPresent(p -> jdbc.sql("UPDATE commits SET parent_sha = :p WHERE id = :id AND parent_sha IS NULL")
                .param("p", p).param("id", s.commitId()).update());
        }
        if (base.isEmpty()) {
            jdbc.sql("""
                    INSERT INTO change_analyses (commit_id, status, analyzer_version, full_suite_reasons)
                    VALUES (:commit, 'NO_BASE', :version, :reasons) ON CONFLICT (commit_id) DO NOTHING""")
                .param("commit", s.commitId()).param("version", ShadowSelectors.ANALYZER_VERSION)
                .param("reasons", new String[] {"first commit: nothing to compare with"}).update();
            return;
        }
        ArchiveSnapshot before;
        ArchiveSnapshot after;
        try {
            before = github.downloadSnapshot(s.installationId(), s.githubRepoId(), s.fullName(),
                                             base.get(), ArchiveSnapshot.Limits.DEFAULT);
            after = github.downloadSnapshot(s.installationId(), s.githubRepoId(), s.fullName(),
                                            s.sha(), ArchiveSnapshot.Limits.DEFAULT);
        } catch (ArchiveSnapshot.UnsafeArchiveException e) {
            throw new PermanentJobFailure("archive refused: " + e.getMessage());
        }
        ChangeAnalysis analysis = new ChangeAnalyzer().analyze(before, after);
        Set<String> oversized = new HashSet<>(before.oversizedPaths());
        oversized.addAll(after.oversizedPaths());
        store(s.commitId(), base.get(), analysis, ShadowSelectors.fullSuiteReasons(analysis, oversized));
    }

    private void store(long commitId, String baseSha, ChangeAnalysis a, List<String> reasons) {
        jdbc.sql("""
                INSERT INTO change_analyses (commit_id, base_sha, status, analyzer_version,
                    full_suite_reasons, categories, files_changed, impacted_tests,
                    test_classes_found, unmapped_files, analysis_ms, change_summary,
                    test_class_names)
                VALUES (:commit, :base, 'DONE', :version, :reasons, :categories, :files, :impacted,
                        :tests, :unmapped, :ms, CAST(:summary AS jsonb), :testNames)
                ON CONFLICT (commit_id) DO NOTHING""")
            .param("commit", commitId).param("base", baseSha)
            .param("version", ShadowSelectors.ANALYZER_VERSION)
            .param("reasons", reasons.toArray(String[]::new))
            .param("categories", a.categories().stream().map(ChangeCategory::name).sorted()
                .toArray(String[]::new))
            .param("files", a.fileChanges().size())
            .param("impacted", a.impactedTests().stream().map(TestImpact::testFqn).distinct()
                .sorted().toArray(String[]::new))
            .param("tests", a.testClasses().size())
            .param("unmapped", a.unmappedFiles().size())
            .param("ms", a.stats().analysisMillis())
            .param("summary", json.writeValueAsString(BatchAnalysis.compact(a)))
            .param("testNames", a.testClasses().stream().map(TestClassInfo::fqn).distinct().sorted()
                .toArray(String[]::new))
            .update();
    }

    /** Writes both shadow selections for this workflow run, then scores them if possible. */
    private void recordAndScore(Subject s) {
        tx.executeWithoutResult(status -> {
            Analysed a = jdbc.sql("""
                    SELECT status, full_suite_reasons, impacted_tests FROM change_analyses
                    WHERE commit_id = :c""")
                .param("c", s.commitId())
                .query((rs, n) -> new Analysed(rs.getString(1),
                        List.of((String[]) rs.getArray(2).getArray()),
                        List.of((String[]) rs.getArray(3).getArray())))
                .single();
            boolean full = !"DONE".equals(a.status()) || !a.fullSuiteReasons().isEmpty();
            List<String> impacted = a.impactedTests();
            // Only results stored before this run asked: the selector can't see the future.
            List<String> recent = jdbc.sql("""
                    SELECT DISTINCT tc.class_name FROM test_results r
                    JOIN test_cases tc ON tc.id = r.test_case_id
                    WHERE r.outcome = 'FAILED' AND r.test_run_id IN (
                        SELECT t.id FROM test_runs t JOIN selections x ON x.id = t.selection_id
                        WHERE x.repository_id = :repo AND t.run_kind = 'FULL'
                          AND t.uploaded_at < :asked
                        ORDER BY t.uploaded_at DESC LIMIT :window)""")
                .param("repo", s.repositoryId()).param("asked", s.createdAt())
                .param("window", ShadowSelectors.HISTORY_WINDOW).query(String.class).list();
            insertShadow(s.selectionId(), ShadowSelectors.B2, full,
                         ShadowSelectors.staticSelection(impacted));
            insertShadow(s.selectionId(), ShadowSelectors.B2_B3, full,
                         ShadowSelectors.withHistory(impacted, recent));
        });
        // Policy P (ML service). Outside the transaction: it is an HTTP call, and if the service
        // is down the two rule-based selectors above are still recorded and scored.
        pShadow.record(s.selectionId(), s.repositoryId(), s.commitId(), s.createdAt());
        evaluator.evaluateIfReady(s.selectionId());
    }

    private void insertShadow(long selectionId, String selector, boolean full, List<String> tests) {
        jdbc.sql("""
                INSERT INTO shadow_selections (selection_id, selector, full_suite, selected_tests)
                VALUES (:s, :selector, :full, :tests) ON CONFLICT (selection_id, selector) DO NOTHING""")
            .param("s", selectionId).param("selector", selector).param("full", full)
            .param("tests", tests.toArray(String[]::new)).update();
    }

    private boolean analysed(long commitId) {
        return jdbc.sql("SELECT count(*) FROM change_analyses WHERE commit_id = :c")
            .param("c", commitId).query(Long.class).single() > 0;
    }

    private Optional<Subject> subject(long selectionId) {
        return jdbc.sql("""
                SELECT s.id, s.repository_id, s.commit_id, c.sha, c.parent_sha,
                       i.github_installation_id, r.github_repo_id, r.full_name, s.created_at
                FROM selections s
                JOIN commits c ON c.id = s.commit_id
                JOIN repositories r ON r.id = s.repository_id
                JOIN installations i ON i.id = r.installation_id
                WHERE s.id = :s""")
            .param("s", selectionId)
            .query((rs, n) -> new Subject(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                    rs.getString(4).trim(), rs.getString(5) == null ? null : rs.getString(5).trim(),
                    rs.getLong(6), rs.getLong(7), rs.getString(8), rs.getTimestamp(9)))
            .optional();
    }

    private record Analysed(String status, List<String> fullSuiteReasons, List<String> impactedTests) {
    }
}
