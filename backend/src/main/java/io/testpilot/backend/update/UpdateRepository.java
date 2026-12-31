package io.testpilot.backend.update;

import io.testpilot.analyzer.select.SelectedTest;
import io.testpilot.analyzer.select.Selection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Updates, selections, selected tests and results (the history logs). */
@Repository
public class UpdateRepository {

    /** The columns of one update row, ready to insert. JSON values are already serialised. */
    public record NewUpdate(long projectId, String beforeSha, String afterSha, String branch, OffsetDateTime pushedAt,
                            String author, String message, String commits, String changedFiles, String changedClasses,
                            String blame, String allTests, String record) {
    }

    private final JdbcClient db;
    private final ObjectMapper json;

    public UpdateRepository(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public long insert(NewUpdate u, Selection s, int durationMs) {
        long id = db.sql("""
                        insert into updates (project_id, before_sha, after_sha, branch, pushed_at, author, message,
                            commits, changed_files, changed_classes, blame, all_tests, record)
                        values (:p, :b, :a, :br, :pa, :au, :m, cast(:c as jsonb), cast(:cf as jsonb),
                            cast(:cc as jsonb), cast(:bl as jsonb), cast(:at as jsonb), cast(:r as jsonb))
                        returning id""")
                .param("p", u.projectId()).param("b", u.beforeSha()).param("a", u.afterSha()).param("br", u.branch())
                .param("pa", u.pushedAt()).param("au", u.author()).param("m", u.message()).param("c", u.commits())
                .param("cf", u.changedFiles()).param("cc", u.changedClasses()).param("bl", u.blame())
                .param("at", u.allTests()).param("r", u.record())
                .query(Long.class).single();
        db.sql("""
                        insert into selections (update_id, mode, reason, total_tests, selected_count, model_version, duration_ms)
                        values (:id, :m, :r, :t, :s, :v, :d)""")
                .param("id", id).param("m", s.mode().name()).param("r", s.reason()).param("t", s.totalTests())
                .param("s", s.tests().size()).param("v", s.modelVersion()).param("d", durationMs).update();
        for (SelectedTest t : s.tests()) {
            db.sql("""
                            insert into selected_tests (update_id, test_class, path, confidence, reason, source)
                            values (:id, :c, :p, :conf, :r, :s)""")
                    .param("id", id).param("c", t.testClass()).param("p", t.path()).param("conf", t.confidence())
                    .param("r", t.reason()).param("s", t.source().name()).update();
        }
        return id;
    }

    public Optional<Long> projectOf(long updateId) {
        return db.sql("select project_id from updates where id = :id").param("id", updateId).query(Long.class).optional();
    }

    public void replaceResults(long updateId, List<Map<String, Object>> classes) {
        db.sql("delete from test_results where update_id = :id").param("id", updateId).update();
        for (Map<String, Object> c : classes) {
            db.sql("""
                            insert into test_results (update_id, test_class, tests, failures, errors, skipped, time_ms)
                            values (:id, :c, :t, :f, :e, :s, :ms)""")
                    .param("id", updateId).param("c", c.get("testClass")).param("t", c.get("tests"))
                    .param("f", c.get("failures")).param("e", c.get("errors")).param("s", c.get("skipped"))
                    .param("ms", c.get("timeMs")).update();
        }
    }

    /** The newest updates of a project, each with its selection, selected tests and test results. */
    public List<Map<String, Object>> history(long projectId, int limit) {
        List<Map<String, Object>> rows = db.sql("""
                        select u.*, s.mode, s.reason, s.total_tests, s.selected_count, s.model_version, s.duration_ms
                        from updates u left join selections s on s.update_id = u.id
                        where u.project_id = :p order by u.received_at desc, u.id desc limit :l""")
                .param("p", projectId).param("l", limit)
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("beforeSha", rs.getString("before_sha"));
                    m.put("afterSha", rs.getString("after_sha"));
                    m.put("branch", rs.getString("branch"));
                    m.put("pushedAt", str(rs.getObject("pushed_at", OffsetDateTime.class)));
                    m.put("receivedAt", str(rs.getObject("received_at", OffsetDateTime.class)));
                    m.put("author", rs.getString("author"));
                    m.put("message", rs.getString("message"));
                    m.put("commits", tree(rs.getString("commits")));
                    m.put("changedFiles", tree(rs.getString("changed_files")));
                    m.put("changedClasses", tree(rs.getString("changed_classes")));
                    m.put("blame", tree(rs.getString("blame")));
                    Map<String, Object> sel = new LinkedHashMap<>();
                    sel.put("mode", rs.getString("mode"));
                    sel.put("reason", rs.getString("reason"));
                    sel.put("totalTests", rs.getInt("total_tests"));
                    sel.put("selectedCount", rs.getInt("selected_count"));
                    sel.put("modelVersion", rs.getString("model_version"));
                    sel.put("durationMs", rs.getInt("duration_ms"));
                    m.put("selection", sel);
                    return m;
                }).list();
        if (rows.isEmpty()) {
            return rows;
        }
        List<Long> ids = rows.stream().map(r -> (Long) r.get("id")).toList();
        Map<Long, List<Map<String, Object>>> tests = new HashMap<>();
        db.sql("select * from selected_tests where update_id in (:ids) order by confidence desc, test_class")
                .param("ids", ids).query((rs, i) -> tests.computeIfAbsent(rs.getLong("update_id"), k -> new ArrayList<>())
                        .add(Map.of("testClass", rs.getString("test_class"), "path", nz(rs.getString("path")),
                                "confidence", rs.getDouble("confidence"), "reason", rs.getString("reason"),
                                "source", rs.getString("source")))).list();
        Map<Long, Map<String, Object>> results = new HashMap<>();
        db.sql("""
                        select update_id, count(*) as classes, sum(tests) as tests,
                               sum(failures + errors) as failed, sum(time_ms) as time_ms
                        from test_results where update_id in (:ids) group by update_id""")
                .param("ids", ids).query((rs, i) -> results.put(rs.getLong("update_id"), Map.of(
                        "classes", rs.getLong("classes"), "tests", rs.getLong("tests"),
                        "failed", rs.getLong("failed"), "timeMs", rs.getLong("time_ms")))).list();
        for (Map<String, Object> r : rows) {
            long id = (Long) r.get("id");
            ((Map<String, Object>) r.get("selection")).put("tests", tests.getOrDefault(id, List.of()));
            r.put("results", results.get(id));
        }
        return rows;
    }

    /** Per test class: how often TestPilot selected it and when it last did. */
    public Map<String, Object[]> selectionCounts(long projectId) {
        Map<String, Object[]> out = new HashMap<>();
        db.sql("""
                        select t.test_class, count(*) as n, max(u.received_at) as last
                        from selected_tests t join updates u on u.id = t.update_id
                        where u.project_id = :p and t.source <> 'FULL_SUITE' group by t.test_class""")
                .param("p", projectId)
                .query((rs, i) -> out.put(rs.getString("test_class"),
                        new Object[] {rs.getLong("n"), str(rs.getObject("last", OffsetDateTime.class))})).list();
        return out;
    }

    public Optional<String> latestSha(long projectId) {
        return db.sql("select after_sha from updates where project_id = :p order by received_at desc, id desc limit 1")
                .param("p", projectId).query(String.class).optional();
    }

    private JsonNode tree(String s) {
        return s == null ? null : json.readTree(s);
    }

    private static String str(OffsetDateTime t) {
        return t == null ? null : t.toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
