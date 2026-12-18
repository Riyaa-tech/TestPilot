package com.testpilot.shadow;

import com.testpilot.results.ResultsController.ResultsStored;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Scores each shadow selection against the real full run of the same workflow run.
 *
 * <p>Example: the full run had 40 test classes taking 100 s, and {@code InterestTest} failed.
 * B2 had picked 3 classes, including {@code InterestTest}, worth 12 s. Score: caught 1 of 1
 * failing classes, 3 of 40 classes, 12% of the test time.
 *
 * <p>Runs when both halves exist, whichever arrives second: the results upload, or the end of
 * the analysis job. Scoring twice is harmless (only unscored rows are updated).
 */
@Component
public class ShadowEvaluator {

    private static final Logger log = LoggerFactory.getLogger(ShadowEvaluator.class);

    /** One test class in the full run. */
    public record ClassResult(String className, boolean failed, long durationMs) {
    }

    /** How one selector did on one full run. */
    public record Score(int failingClasses, int caught, List<String> missed, int classesRun,
                        int classesSelected, long selectedMs, long totalMs) {
    }

    private final JdbcClient jdbc;

    public ShadowEvaluator(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener
    public void onResultsStored(ResultsStored event) {
        try {
            evaluateIfReady(event.selectionId());
        } catch (RuntimeException e) {
            // Never fail the upload: the analysis job scores it again when it finishes.
            log.warn("Shadow evaluation of selection {} failed: {}", event.selectionId(),
                     e.getClass().getSimpleName());
        }
    }

    /** Scores the selection's shadow selections if its FULL results are stored. */
    public void evaluateIfReady(long selectionId) {
        Optional<String> kind = jdbc.sql("SELECT run_kind FROM test_runs WHERE selection_id = :s")
            .param("s", selectionId).query(String.class).optional();
        if (kind.isEmpty() || !"FULL".equals(kind.get())) {
            return; // A selected run can't show what a selector would have missed.
        }
        List<ClassResult> results = jdbc.sql("""
                SELECT tc.class_name, r.outcome, r.duration_ms FROM test_results r
                JOIN test_cases tc ON tc.id = r.test_case_id
                JOIN test_runs t ON t.id = r.test_run_id
                WHERE t.selection_id = :s""")
            .param("s", selectionId)
            .query((rs, n) -> new ClassResult(rs.getString("class_name"),
                    "FAILED".equals(rs.getString("outcome")), rs.getLong("duration_ms")))
            .list();
        jdbc.sql("""
                SELECT id, full_suite, selected_tests FROM shadow_selections
                WHERE selection_id = :s AND evaluated_at IS NULL""")
            .param("s", selectionId)
            .query((rs, n) -> Map.entry(rs.getLong("id"), score(rs.getBoolean("full_suite"),
                    Set.of((String[]) rs.getArray("selected_tests").getArray()), results)))
            .list()
            .forEach(e -> save(e.getKey(), e.getValue()));
    }

    /** Pure scoring: which failing classes were selected, and what share of the time. */
    public static Score score(boolean fullSuite, Set<String> selected, List<ClassResult> results) {
        int failing = 0;
        int caught = 0;
        int chosen = 0;
        long selectedMs = 0;
        long totalMs = 0;
        List<String> missed = new ArrayList<>();
        for (ClassResult r : results) {
            boolean in = fullSuite || selected.contains(r.className());
            totalMs += r.durationMs();
            if (in) {
                chosen++;
                selectedMs += r.durationMs();
            }
            if (r.failed()) {
                failing++;
                if (in) {
                    caught++;
                } else {
                    missed.add(r.className());
                }
            }
        }
        missed.sort(null);
        return new Score(failing, caught, List.copyOf(missed), results.size(), chosen, selectedMs,
                         totalMs);
    }

    private void save(long shadowId, Score s) {
        jdbc.sql("""
                UPDATE shadow_selections SET evaluated_at = now(), failing_classes = :failing,
                    caught = :caught, missed_tests = :missed, classes_run = :run,
                    classes_selected = :chosen, selected_ms = :selectedMs, total_ms = :totalMs
                WHERE id = :id AND evaluated_at IS NULL""")
            .param("id", shadowId).param("failing", s.failingClasses()).param("caught", s.caught())
            .param("missed", s.missed().toArray(String[]::new)).param("run", s.classesRun())
            .param("chosen", s.classesSelected()).param("selectedMs", s.selectedMs())
            .param("totalMs", s.totalMs()).update();
    }

    /**
     * Markdown lines for the check run, e.g. "B2_static would have run 3 of 40 test classes
     * (12% of the test time) and caught 1 of 1 failing classes."
     */
    public List<String> describe(long selectionId) {
        Optional<String[]> reasons = jdbc.sql("""
                SELECT a.full_suite_reasons FROM change_analyses a
                JOIN selections s ON s.commit_id = a.commit_id WHERE s.id = :s""")
            .param("s", selectionId)
            .query((rs, n) -> (String[]) rs.getArray("full_suite_reasons").getArray()).optional();
        if (reasons.isEmpty()) {
            boolean queued = jdbc.sql("SELECT count(*) FROM jobs WHERE dedupe_key = :k")
                .param("k", ShadowAnalysisJob.dedupeKey(selectionId)).query(Long.class).single() > 0;
            return queued ? List.of("Shadow analysis not finished yet.") : List.of();
        }
        List<String> lines = new ArrayList<>();
        if (reasons.get().length > 0) {
            lines.add("Only the full suite is safe for this change: " + String.join("; ", reasons.get()) + ".");
        }
        jdbc.sql("""
                SELECT selector, full_suite, cardinality(selected_tests) AS picked, evaluated_at,
                       failing_classes, caught, classes_run, classes_selected, selected_ms, total_ms
                FROM shadow_selections WHERE selection_id = :s ORDER BY selector""")
            .param("s", selectionId)
            .query((rs, n) -> {
                String name = rs.getString("selector");
                if (rs.getBoolean("full_suite")) {
                    return "`%s` would have run all tests.".formatted(name);
                }
                if (rs.getTimestamp("evaluated_at") == null) {
                    return "`%s` would have run %d test classes.".formatted(name, rs.getInt("picked"));
                }
                long total = rs.getLong("total_ms");
                return "`%s` would have run %d of %d test classes (%s of the test time) and caught %d of %d failing classes."
                    .formatted(name, rs.getInt("classes_selected"), rs.getInt("classes_run"),
                               total == 0 ? "n/a" : Math.round(100.0 * rs.getLong("selected_ms") / total) + "%",
                               rs.getInt("caught"), rs.getInt("failing_classes"));
            })
            .list().forEach(lines::add);
        return lines;
    }
}
