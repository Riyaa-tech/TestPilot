package com.testpilot.dashboard;

import com.testpilot.dashboard.DashboardViews.Analysis;
import com.testpilot.dashboard.DashboardViews.ClassResult;
import com.testpilot.dashboard.DashboardViews.ModelAnswer;
import com.testpilot.dashboard.DashboardViews.RepositoryItem;
import com.testpilot.dashboard.DashboardViews.RepositoryPage;
import com.testpilot.dashboard.DashboardViews.RunDetail;
import com.testpilot.dashboard.DashboardViews.RunItem;
import com.testpilot.dashboard.DashboardViews.RunResult;
import com.testpilot.dashboard.DashboardViews.ShadowDetail;
import com.testpilot.dashboard.DashboardViews.ShadowRun;
import com.testpilot.dashboard.DashboardViews.ShadowSummary;
import com.testpilot.dashboard.DashboardViews.TestRisk;
import com.testpilot.selection.SelectionPolicy;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads dashboard data. Every query starts from "repositories this GitHub user may see"
 * ({@code user_repo_access}, copied from GitHub at login), so one person can never read another
 * repository's runs, even by guessing ids. Example: Asha asks for run 42 of
 * {@code demo-org/payroll}; she has no access, so the answer is "not found", the same as for a
 * run that doesn't exist.
 */
@Service
@Transactional(readOnly = true)
public class DashboardService {

    /** Runs per page. */
    public static final int PAGE_SIZE = 50;

    private static final String VISIBLE_REPOSITORIES = """
            SELECT r.id, r.full_name, r.enabled, a.role,
                   (SELECT count(*) FROM test_runs t JOIN selections s ON s.id = t.selection_id
                    WHERE s.repository_id = r.id AND t.run_kind = 'FULL') AS full_runs,
                   (SELECT max(s.created_at) FROM selections s WHERE s.repository_id = r.id) AS last_run_at
            FROM repositories r
            JOIN user_repo_access a ON a.repository_id = r.id
            JOIN users u ON u.id = a.user_id
            JOIN installations i ON i.id = r.installation_id
            WHERE u.github_id = :user AND i.suspended_at IS NULL
            """;

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public DashboardService(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<RepositoryItem> repositories(long githubUserId) {
        return jdbc.sql(VISIBLE_REPOSITORIES + " ORDER BY r.full_name")
            .param("user", githubUserId).query((rs, n) -> repository(rs)).list();
    }

    public Optional<RepositoryPage> repository(long githubUserId, long repositoryId, Long before) {
        Optional<RepositoryItem> repo = visible(githubUserId, repositoryId);
        if (repo.isEmpty()) {
            return Optional.empty();
        }
        List<ShadowSummary> summary = jdbc.sql("""
                SELECT selector, evaluated_runs, runs_with_failures, runs_with_a_miss, full_suite_runs,
                       failing_classes_caught, failing_classes_total, time_share
                FROM shadow_summary WHERE repository_id = :repo ORDER BY selector""")
            .param("repo", repositoryId)
            .query((rs, n) -> new ShadowSummary(rs.getString(1), rs.getLong(2), rs.getLong(3),
                    rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7),
                    rs.getObject(8) == null ? null : rs.getDouble(8)))
            .list();
        List<RunItem> runs = runs("s.repository_id = :repo AND (CAST(:before AS BIGINT) IS NULL OR s.id < :before)",
                                  Map.of("repo", repositoryId), before, PAGE_SIZE + 1);
        Long next = null;
        if (runs.size() > PAGE_SIZE) {
            runs = runs.subList(0, PAGE_SIZE);
            next = runs.get(PAGE_SIZE - 1).id();
        }
        return Optional.of(new RepositoryPage(repo.get(), summary, runs, next));
    }

    public Optional<RunDetail> run(long githubUserId, long selectionId) {
        Optional<Long> repoId = jdbc.sql("SELECT repository_id FROM selections WHERE id = :id")
            .param("id", selectionId).query(Long.class).optional();
        Optional<RepositoryItem> repo = repoId.flatMap(id -> visible(githubUserId, id));
        if (repo.isEmpty()) {
            return Optional.empty();
        }
        RunItem run = runs("s.id = :id", Map.of("id", selectionId), null, 1).get(0);
        String reasonText = jdbc.sql("SELECT reason_text FROM selections WHERE id = :id")
            .param("id", selectionId).query(String.class).single();
        Analysis analysis = jdbc.sql("""
                SELECT a.status, a.base_sha, a.full_suite_reasons, a.categories, a.files_changed,
                       a.impacted_tests, a.test_classes_found, a.analysis_ms, a.error
                FROM change_analyses a JOIN selections s ON s.commit_id = a.commit_id
                WHERE s.id = :id""")
            .param("id", selectionId)
            .query((rs, n) -> new Analysis(rs.getString(1), trim(rs.getString(2)),
                    strings(rs.getArray(3)), strings(rs.getArray(4)), rs.getInt(5),
                    strings(rs.getArray(6)), rs.getInt(7), rs.getLong(8), rs.getString(9)))
            .optional().orElse(null);
        List<ShadowDetail> shadow = jdbc.sql(SHADOW_COLUMNS + """
                , sh.selected_tests, sh.missed_tests, sh.details::text AS details FROM shadow_selections sh
                WHERE sh.selection_id = :id ORDER BY sh.selector""")
            .param("id", selectionId)
            .query((rs, n) -> new ShadowDetail(shadowRun(rs), strings(rs.getArray("selected_tests")),
                    strings(rs.getArray("missed_tests")), modelAnswer(rs.getString("details"))))
            .list();
        List<ClassResult> classes = jdbc.sql("""
                SELECT tc.class_name, r.outcome, r.tests, r.failed_tests, r.duration_ms
                FROM test_results r
                JOIN test_runs t ON t.id = r.test_run_id
                JOIN test_cases tc ON tc.id = r.test_case_id
                WHERE t.selection_id = :id
                ORDER BY (r.outcome = 'FAILED') DESC, r.duration_ms DESC, tc.class_name""")
            .param("id", selectionId)
            .query((rs, n) -> new ClassResult(rs.getString(1), rs.getString(2), rs.getInt(3),
                    rs.getInt(4), rs.getLong(5)))
            .list();
        return Optional.of(new RunDetail(repo.get(), run, reasonText, analysis, shadow, classes));
    }

    private Optional<RepositoryItem> visible(long githubUserId, long repositoryId) {
        return jdbc.sql(VISIBLE_REPOSITORIES + " AND r.id = :repo")
            .param("user", githubUserId).param("repo", repositoryId)
            .query((rs, n) -> repository(rs)).optional();
    }

    private static RepositoryItem repository(ResultSet rs) throws SQLException {
        long fullRuns = rs.getLong("full_runs");
        return new RepositoryItem(rs.getLong("id"), rs.getString("full_name"), rs.getString("role"),
                SelectionPolicy.decide(rs.getBoolean("enabled"), fullRuns).reason(), fullRuns,
                SelectionPolicy.MIN_FULL_RUNS, instant(rs.getTimestamp("last_run_at")));
    }

    private static final String SHADOW_COLUMNS = """
            SELECT sh.selection_id, sh.selector, sh.full_suite, cardinality(sh.selected_tests) AS picked,
                   sh.evaluated_at IS NOT NULL AS evaluated, sh.failing_classes, sh.caught,
                   sh.classes_run, sh.classes_selected, sh.selected_ms, sh.total_ms
            """;

    private List<RunItem> runs(String where, Map<String, Object> params, Long before, int limit) {
        List<Object[]> rows = jdbc.sql("""
                SELECT s.id, s.created_at, c.sha, c.branch, s.run_id, s.run_attempt, s.event_name,
                       s.decision, s.reason, t.run_kind, t.tests, t.failures + t.errors AS failed,
                       t.skipped, t.duration_ms, a.status AS analysis_status
                FROM selections s
                JOIN commits c ON c.id = s.commit_id
                LEFT JOIN test_runs t ON t.selection_id = s.id
                LEFT JOIN change_analyses a ON a.commit_id = s.commit_id
                WHERE\s""" + where + " ORDER BY s.id DESC LIMIT :limit")
            .params(params).param("before", before).param("limit", limit)
            .query((rs, n) -> new Object[] {rs.getLong(1), instant(rs.getTimestamp(2)), trim(rs.getString(3)),
                    rs.getString(4), rs.getLong(5), rs.getInt(6), rs.getString(7), rs.getString(8),
                    rs.getString(9),
                    rs.getString(10) == null ? null : new RunResult(rs.getString(10), rs.getInt(11),
                            rs.getInt(12), rs.getInt(13), rs.getLong(14)),
                    rs.getString(15)})
            .list();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ShadowRun>> shadow = new LinkedHashMap<>();
        jdbc.sql(SHADOW_COLUMNS + " FROM shadow_selections sh WHERE sh.selection_id = ANY(:ids) ORDER BY sh.selector")
            .param("ids", rows.stream().map(r -> (Long) r[0]).toArray(Long[]::new))
            .query(rs -> {
                shadow.computeIfAbsent(rs.getLong("selection_id"), k -> new ArrayList<>()).add(shadowRun(rs));
            });
        return rows.stream().map(r -> new RunItem((Long) r[0], (java.time.Instant) r[1], (String) r[2],
                (String) r[3], (Long) r[4], (Integer) r[5], (String) r[6], (String) r[7],
                (String) r[8], (RunResult) r[9], (String) r[10],
                shadow.getOrDefault((Long) r[0], List.of()))).toList();
    }

    /** The riskiest test classes shown per run (the rest are counted, not listed). */
    static final int MODEL_TESTS_SHOWN = 50;

    /** Policy P's details JSON as a view, or null for the rule-based selectors. */
    private ModelAnswer modelAnswer(String details) {
        if (details == null) {
            return null;
        }
        JsonNode d = json.readTree(details);
        List<TestRisk> tests = new ArrayList<>();
        for (JsonNode t : d.path("tests")) {
            if (tests.size() == MODEL_TESTS_SHOWN) {
                break;
            }
            List<String> reasons = new ArrayList<>();
            t.path("reasons").forEach(r -> reasons.add(r.asText()));
            tests.add(new TestRisk(t.path("test").asText(), t.path("probability").asDouble(),
                                   t.path("selected").asBoolean(), reasons));
        }
        return new ModelAnswer(d.path("modelVersion").asText(null), d.path("decision").asText(null),
                               d.path("reason").asText(null), d.path("tests").size(), tests);
    }

    private static ShadowRun shadowRun(ResultSet rs) throws SQLException {
        return new ShadowRun(rs.getString("selector"), rs.getBoolean("full_suite"), rs.getInt("picked"),
                rs.getBoolean("evaluated"), (Integer) rs.getObject("failing_classes"),
                (Integer) rs.getObject("caught"), (Integer) rs.getObject("classes_run"),
                (Integer) rs.getObject("classes_selected"), (Long) rs.getObject("selected_ms"),
                (Long) rs.getObject("total_ms"));
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : List.of((String[]) array.getArray());
    }

    private static java.time.Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }
}
