package io.testpilot.backend.update;

import io.testpilot.analyzer.UpdateAnalysis;
import io.testpilot.analyzer.UpdateAnalyzer;
import io.testpilot.analyzer.UpdateRecord;
import io.testpilot.analyzer.change.ChangedClass;
import io.testpilot.analyzer.git.BlameLine;
import io.testpilot.analyzer.git.Commit;
import io.testpilot.analyzer.git.FileDiff;
import io.testpilot.analyzer.select.Selection;
import io.testpilot.analyzer.select.TestSelector;
import io.testpilot.backend.config.TestPilotProperties;
import io.testpilot.backend.project.Project;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Handles one code update from the GitHub Action: analyse it (git output + sources), select tests
 * (ML model, dependency analysis, full suite as last resort), store it in the history and tell the
 * owner's open dashboards.
 */
@Service
public class UpdateService {

    private static final Logger log = LoggerFactory.getLogger(UpdateService.class);

    private final UpdateRepository updates;
    private final MlScorer scorer;
    private final UpdateEvents events;
    private final ObjectMapper json;
    private final TestSelector selector;

    public UpdateService(UpdateRepository updates, MlScorer scorer, UpdateEvents events, ObjectMapper json,
                         TestPilotProperties props) {
        this.updates = updates;
        this.scorer = scorer;
        this.events = events;
        this.json = json;
        this.selector = new TestSelector(props.selection().threshold(), props.selection().expandFloor());
    }

    public record Result(long updateId, Selection selection) {
    }

    @Transactional
    public Result process(Project project, UpdateRecord record) {
        long start = System.nanoTime();
        UpdateAnalysis analysis = UpdateAnalyzer.analyze(record);
        Selection selection = selector.select(analysis, scorer);
        int ms = (int) ((System.nanoTime() - start) / 1_000_000);

        Commit head = analysis.commits().isEmpty() ? null : analysis.commits().get(0);
        UpdateRepository.NewUpdate row = new UpdateRepository.NewUpdate(project.id(), blank(record.before()),
                record.after(), record.branch(), head == null ? null : head.date(),
                head == null ? null : head.author(), head == null ? null : head.subject(),
                write(commits(analysis.commits())), write(files(analysis.diffs())),
                write(classes(analysis)), write(blame(analysis.blame())),
                write(analysis.features().values().stream().map(f -> Map.of("testClass", f.testClass(), "path", f.path())).toList()),
                write(withoutSources(record)));
        long id = updates.insert(row, selection, ms);
        log.info("Update {} for {}: {} {} of {} tests in {} ms", id, project.fullName(), selection.mode(),
                selection.tests().size(), selection.totalTests(), ms);
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "update");
        event.put("projectId", project.id());
        event.put("updateId", id);
        event.put("mode", selection.mode().name());
        events.publish(project.ownerId(), write(event));
        return new Result(id, selection);
    }

    static List<Map<String, Object>> commits(List<Commit> commits) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Commit c : commits) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sha", c.sha());
            m.put("author", c.author());
            m.put("date", c.date() == null ? null : c.date().toString());
            m.put("message", c.subject());
            out.add(m);
        }
        return out;
    }

    static List<Map<String, Object>> files(List<FileDiff> diffs) {
        return diffs.stream().map(d -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("path", d.path());
            m.put("oldPath", d.oldPath());
            m.put("status", d.status().name());
            m.put("added", d.linesAdded());
            m.put("removed", d.linesRemoved());
            return m;
        }).toList();
    }

    static List<Map<String, Object>> classes(UpdateAnalysis a) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ChangedClass c : a.changes().classes().values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", c.name());
            m.put("path", c.path());
            m.put("kind", c.kind().name());
            m.put("test", c.test());
            m.put("behavioural", c.behavioural());
            m.put("methods", c.methods().stream().sorted().toList());
            m.put("dependents", a.graph().dependents(c.name()));
            out.add(m);
        }
        return out;
    }

    /** Per changed file: the earlier commits that last touched the changed lines (from git blame). */
    static List<Map<String, Object>> blame(List<BlameLine> lines) {
        Map<String, Map<String, Map<String, Object>>> byFile = new TreeMap<>();
        for (BlameLine l : lines) {
            Map<String, Object> c = byFile.computeIfAbsent(l.path(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(l.sha(), k -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("sha", l.sha());
                        m.put("author", l.author());
                        m.put("time", l.time().toString());
                        m.put("summary", l.summary());
                        m.put("lines", 0);
                        return m;
                    });
            c.put("lines", (int) c.get("lines") + 1);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        byFile.forEach((path, commits) -> out.add(Map.of("path", path, "commits", List.copyOf(commits.values()))));
        return out;
    }

    static Map<String, Object> withoutSources(UpdateRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", r.schema());
        m.put("repository", r.repository());
        m.put("branch", r.branch());
        m.put("before", r.before());
        m.put("after", r.after());
        m.put("buildTool", r.buildTool());
        m.put("buildFiles", r.buildFiles());
        m.put("git", r.git());
        m.put("event", r.event());
        m.put("sourceFiles", r.files().size());
        return m;
    }

    private String write(Object o) {
        return json.writeValueAsString(o);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
