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
 * The API the GitHub Action calls. It authenticates with a GitHub Actions OIDC token (the workflow
 * TestPilot installs: no secret needed) or with a project token ({@code tp_...}, manual setups).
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
    private final GitHubOidc oidc;

    public ActionController(ProjectRepository projects, UpdateService service, UpdateRepository updates,
                            TestPilotProperties props, GitHubOidc oidc) {
        this.projects = projects;
        this.service = service;
        this.updates = updates;
        this.props = props;
        this.oidc = oidc;
    }

    @PostMapping("/updates")
    public Map<String, Object> update(@RequestHeader(value = "Authorization", required = false) String auth,
                                      @RequestBody UpdateRecord record, HttpServletRequest req) {
        if (req.getContentLengthLong() > props.maxRecordBytes()) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Update record too large");
        }
        List<Project> targets = projects(auth);
        if (!UpdateRecord.SCHEMA.equals(record.schema())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported record schema: " + record.schema());
        }
        String repository = targets.getFirst().fullName();
        if (record.repository() == null || !record.repository().equalsIgnoreCase(repository)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This authorization is for " + repository + ", not " + record.repository());
        }
        if (record.after() == null || !SHA.matcher(record.after()).matches()
                || (record.before() != null && !record.before().isEmpty() && !SHA.matcher(record.before()).matches())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "before/after must be 40-character commit SHAs");
        }
        // Several users can have a project for the same repository: each gets the update in its history.
        UpdateService.Result result = null;
        for (Project project : targets) {
            UpdateService.Result r = service.process(project, record);
            result = result == null ? r : result;
        }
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
        List<Project> targets = projects(auth);
        List<Long> ids = targets.stream().map(Project::id).toList();
        if (updates.projectOf(id).filter(ids::contains).isEmpty()) {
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
        for (long sibling : updates.sameCommitInOtherProjects(id, ids)) {
            updates.replaceResults(sibling, rows);
        }
        return Map.of("updateId", id, "classes", rows.size());
    }

    /** The projects this request may report for: the token's project, or every project of the OIDC repository. */
    private List<Project> projects(String auth) {
        if (auth == null || !auth.startsWith("Bearer ")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing authorization");
        }
        String token = auth.substring("Bearer ".length()).trim();
        if (token.startsWith("tp_")) {
            return List.of(projects.findByToken(token)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown project token")));
        }
        if (!GitHubOidc.looksLikeJwt(token)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown authorization");
        }
        GitHubOidc.Identity id = oidc.verify(token);
        String[] parts = id.repository().split("/", 2);
        List<Project> found = projects.findByRepository(parts[0], parts[1]);
        if (found.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No TestPilot project for " + id.repository()
                    + ". Add it in the TestPilot dashboard.");
        }
        return found;
    }
}
