package io.testpilot.backend.update;

import io.testpilot.analyzer.UpdateRecord;
import io.testpilot.analyzer.select.SelectedTest;
import io.testpilot.backend.config.TestPilotProperties;
import io.testpilot.backend.project.Project;
import io.testpilot.backend.project.ProjectRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The API the GitHub Action calls, authenticated with the project token.
 *
 * <pre>
 * POST /api/actions/updates                 code update record  -> tests to run
 * POST /api/actions/updates/{id}/results    JUnit results of the tests that ran
 * </pre>
 */
@RestController
@RequestMapping("/api/actions")
public class ActionController {

    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{40}$");
    private static final Pattern CLASS = Pattern.compile("^[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)*$");

    private final ProjectRepository projects;
    private final UpdateService service;
    private final UpdateRepository updates;
    private final TestPilotProperties props;

    public ActionController(ProjectRepository projects, UpdateService service, UpdateRepository updates,
                            TestPilotProperties props) {
        this.projects = projects;
        this.service = service;
        this.updates = updates;
        this.props = props;
    }

    @PostMapping("/updates")
    public Map<String, Object> update(@RequestHeader(value = "Authorization", required = false) String auth,
                                      @RequestBody UpdateRecord record, HttpServletRequest req) {
        if (req.getContentLengthLong() > props.maxRecordBytes()) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Update record too large");
        }
        Project project = project(auth);
        if (!UpdateRecord.SCHEMA.equals(record.schema())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported record schema: " + record.schema());
        }
        if (record.repository() == null || !record.repository().equalsIgnoreCase(project.fullName())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This token belongs to " + project.fullName() + ", not " + record.repository());
        }
        if (record.after() == null || !SHA.matcher(record.after()).matches()
                || (record.before() != null && !record.before().isEmpty() && !SHA.matcher(record.before()).matches())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "before/after must be 40-character commit SHAs");
        }
        UpdateService.Result result = service.process(project, record);
        List<Map<String, Object>> tests = new ArrayList<>();
        for (SelectedTest t : result.selection().tests()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("testClass", t.testClass());
            m.put("path", t.path());
            m.put("confidence", t.confidence());
            m.put("reason", t.reason());
            m.put("source", t.source().name());
            tests.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("updateId", result.updateId());
        out.put("mode", result.selection().mode().name());
        out.put("reason", result.selection().reason());
        out.put("totalTests", result.selection().totalTests());
        out.put("modelVersion", result.selection().modelVersion());
        out.put("tests", tests);
        return out;
    }

    public record Results(String mode, List<ClassResult> classes) {
    }

    public record ClassResult(String testClass, int tests, int failures, int errors, int skipped, long timeMs) {
    }

    @PostMapping("/updates/{id}/results")
    public Map<String, Object> results(@RequestHeader(value = "Authorization", required = false) String auth,
                                       @PathVariable long id, @RequestBody Results body) {
        Project project = project(auth);
        if (updates.projectOf(id).filter(p -> p == project.id()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Update not found for this project");
        }
        List<ClassResult> classes = body.classes() == null ? List.of() : body.classes();
        if (classes.size() > 20_000) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Too many test classes");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ClassResult c : classes) {
            if (c.testClass() == null || c.testClass().length() > 500 || !CLASS.matcher(c.testClass()).matches()
                    || c.tests() < 0 || c.failures() < 0 || c.errors() < 0 || c.skipped() < 0 || c.timeMs() < 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid result for " + c.testClass());
            }
            rows.add(Map.of("testClass", c.testClass(), "tests", c.tests(), "failures", c.failures(),
                    "errors", c.errors(), "skipped", c.skipped(), "timeMs", c.timeMs()));
        }
        updates.replaceResults(id, rows);
        return Map.of("updateId", id, "classes", rows.size());
    }

    private Project project(String auth) {
        if (auth == null || !auth.startsWith("Bearer tp_")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing project token");
        }
        return projects.findByToken(auth.substring("Bearer ".length()).trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown project token"));
    }
}
