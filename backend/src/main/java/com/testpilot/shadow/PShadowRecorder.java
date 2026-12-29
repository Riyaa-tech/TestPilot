package com.testpilot.shadow;

import com.testpilot.system.MlServiceClient;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Records policy P's shadow answer for one workflow run, as the selector {@code P_shadow}.
 *
 * <p>The backend gathers the inputs (the analyzer's change summary, every test class with its
 * static path, and the repository's earlier full runs) and the ML service computes the answer
 * with the research code and the trained model. The row is then scored against the real full
 * run like the other selectors.
 *
 * <p><b>Shadow only.</b> Nothing here changes what GitHub Actions runs. If the ML service is
 * down or has no model, no P row is written and everything else carries on.
 */
@Component
public class PShadowRecorder {

    public static final String SELECTOR = "P_shadow";

    /** Earlier full runs sent to the model, newest first (keeps the request bounded). */
    public static final int HISTORY_RUNS = 300;

    private static final Logger log = LoggerFactory.getLogger(PShadowRecorder.class);

    private final JdbcClient jdbc;
    private final MlServiceClient ml;
    private final ObjectMapper json;

    public PShadowRecorder(JdbcClient jdbc, MlServiceClient ml, ObjectMapper json) {
        this.jdbc = jdbc;
        this.ml = ml;
        this.json = json;
    }

    record Analysis(String status, List<String> fullSuiteReasons, String summary, List<String> testNames) {
    }

    public void record(long selectionId, long repositoryId, long commitId, Timestamp asked) {
        Optional<Analysis> found = jdbc.sql("""
                SELECT status, full_suite_reasons, change_summary::text, test_class_names
                FROM change_analyses WHERE commit_id = :c""")
            .param("c", commitId)
            .query((rs, n) -> new Analysis(rs.getString(1),
                    List.of((String[]) rs.getArray(2).getArray()), rs.getString(3),
                    rs.getArray(4) == null ? null : List.of((String[]) rs.getArray(4).getArray())))
            .optional();
        if (found.isEmpty()) {
            return;
        }
        Analysis a = found.get();
        if (!"DONE".equals(a.status())) {
            // Like P's Layer 0 ("analysis incomplete"): no trustworthy analysis, run everything.
            insert(selectionId, true, List.of(), Map.of("decision", "FULL",
                "reason", "change analysis unavailable"));
            return;
        }
        if (a.summary() == null || a.testNames() == null) {
            return; // Analysed before M14: the model's inputs weren't stored.
        }
        JsonNode summary = json.readTree(a.summary());
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("change", json.convertValue(summary, Map.class));
        request.put("tests", tests(summary, a.testNames()));
        request.put("history", history(repositoryId, asked));

        Optional<JsonNode> answer = ml.shadowP(request);
        if (answer.isEmpty()) {
            log.warn("P shadow skipped for selection {}: ML service unavailable", selectionId);
            return;
        }
        JsonNode body = answer.get();
        // TestPilot's own Layer 0 reasons (e.g. a changed Java file too big to read) also apply:
        // the model never overrules a reason to run everything.
        boolean full = "FULL".equals(body.path("decision").asText()) || !a.fullSuiteReasons().isEmpty();
        List<String> selected = new ArrayList<>();
        for (JsonNode t : body.path("tests")) {
            if (t.path("selected").asBoolean()) {
                selected.add(t.path("test").asText());
            }
        }
        insert(selectionId, full, selected.stream().sorted().toList(), json.convertValue(body, Map.class));
    }

    /** Every test class in the head commit, with its shortest static path (null = none). */
    static List<Map<String, Object>> tests(JsonNode summary, List<String> testNames) {
        Map<String, Map<String, Object>> byName = new LinkedHashMap<>();
        for (String name : testNames) {
            Map<String, Object> t = new HashMap<>();
            t.put("test", topLevel(name));
            t.put("distance", null);
            t.put("viaSubtype", false);
            byName.putIfAbsent(topLevel(name), t);
        }
        for (JsonNode i : summary.path("impacted")) {
            String name = topLevel(i.path("test").asText());
            int distance = i.path("distance").asInt();
            Map<String, Object> t = byName.computeIfAbsent(name, k -> {
                Map<String, Object> m = new HashMap<>();
                m.put("test", k);
                return m;
            });
            Object old = t.get("distance");
            if (old == null || distance < (Integer) old) {
                t.put("distance", distance);
                t.put("viaSubtype", i.path("viaSubtype").asBoolean());
            }
        }
        return List.copyOf(byName.values());
    }

    /** Same rule as the research pipeline: a nested class counts as its file's top-level class. */
    static String topLevel(String name) {
        int dollar = name.indexOf('$');
        return dollar < 0 ? name : name.substring(0, dollar);
    }

    /**
     * One entry per test class per earlier FULL run, numbered 1, 2, 3, ... oldest first. Only
     * runs uploaded before this run asked: the model can't see the future. Skipped classes are
     * left out (they didn't run). Nested classes are merged into their top-level class: failed
     * if any part failed, durations added up.
     */
    private List<Map<String, Object>> history(long repositoryId, Timestamp asked) {
        record Row(int build, String test, boolean failed, long ms) {
        }
        List<Row> rows = jdbc.sql("""
                WITH runs AS (
                    SELECT t.id, t.uploaded_at FROM test_runs t
                    JOIN selections x ON x.id = t.selection_id
                    WHERE x.repository_id = :repo AND t.run_kind = 'FULL' AND t.uploaded_at < :asked
                    ORDER BY t.uploaded_at DESC, t.id DESC LIMIT :limit),
                numbered AS (
                    SELECT id, row_number() OVER (ORDER BY uploaded_at, id) AS build FROM runs)
                SELECT n.build, tc.class_name, r.outcome, r.duration_ms
                FROM numbered n
                JOIN test_results r ON r.test_run_id = n.id
                JOIN test_cases tc ON tc.id = r.test_case_id
                WHERE r.outcome IN ('PASSED', 'FAILED')
                ORDER BY n.build, tc.class_name""")
            .param("repo", repositoryId).param("asked", asked).param("limit", HISTORY_RUNS)
            .query((rs, n) -> new Row(rs.getInt(1), topLevel(rs.getString(2)),
                    "FAILED".equals(rs.getString(3)), rs.getLong(4)))
            .list();
        return merged(rows.stream().map(r -> new Object[] {r.build(), r.test(), r.failed(), r.ms()})
            .toList());
    }

    /** Merges rows {build, topLevelTest, failed, ms} into one entry per (build, test). */
    static List<Map<String, Object>> merged(List<Object[]> rows) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Object[] r : rows) {
            int build = (Integer) r[0];
            String test = (String) r[1];
            boolean failed = (Boolean) r[2];
            long ms = (Long) r[3];
            Map<String, Object> h = out.computeIfAbsent(build + "\u0000" + test, k -> {
                Map<String, Object> m = new HashMap<>();
                m.put("build", build);
                m.put("testClass", test);
                m.put("outcome", "passed");
                m.put("durationS", 0.0);
                return m;
            });
            if (failed) {
                h.put("outcome", "failed");
            }
            h.put("durationS", (Double) h.get("durationS") + ms / 1000.0);
        }
        return List.copyOf(out.values());
    }

    private void insert(long selectionId, boolean full, List<String> tests, Map<?, ?> details) {
        jdbc.sql("""
                INSERT INTO shadow_selections (selection_id, selector, full_suite, selected_tests, details)
                VALUES (:s, :selector, :full, :tests, CAST(:details AS jsonb))
                ON CONFLICT (selection_id, selector) DO NOTHING""")
            .param("s", selectionId).param("selector", SELECTOR).param("full", full)
            .param("tests", tests.toArray(String[]::new))
            .param("details", json.writeValueAsString(details))
            .update();
    }
}
