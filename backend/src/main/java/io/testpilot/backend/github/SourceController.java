package io.testpilot.backend.github;

import io.testpilot.backend.config.ApiError;
import io.testpilot.backend.config.TestPilotProperties;
import io.testpilot.backend.project.Project;
import io.testpilot.backend.project.ProjectRepository;
import io.testpilot.backend.update.UpdateRepository;
import io.testpilot.backend.user.AppUser;
import io.testpilot.backend.user.SessionLogin;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A project's current source code and test suite, read from GitHub at one exact commit: the commit
 * of the latest update TestPilot received, or the head of the default branch.
 */
@RestController
@RequestMapping("/api/projects/{id}")
public class SourceController {

    private static final Pattern TEST_FILE = Pattern.compile("(^|.*/)src/test/.*(Test|Tests|IT|TestCase)\\.java$");

    private final ProjectRepository projects;
    private final UpdateRepository updates;
    private final GitHubClient github;
    private final SessionLogin session;
    private final TestPilotProperties props;

    public SourceController(ProjectRepository projects, UpdateRepository updates, GitHubClient github,
                            SessionLogin session, TestPilotProperties props) {
        this.projects = projects;
        this.updates = updates;
        this.github = github;
        this.session = session;
        this.props = props;
    }

    /** Every file of the repository at the commit, with links to GitHub. */
    @GetMapping("/tree")
    public Map<String, Object> tree(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                    @RequestParam(required = false) String ref, HttpServletRequest req) {
        Project p = owned(user, id);
        String token = session.githubToken(req);
        String sha = resolve(p, ref, token);
        GitHubClient.Tree tree = github.tree(p.repoOwner(), p.repoName(), sha, token);
        List<Map<String, Object>> files = tree.files().stream().map(f -> Map.<String, Object>of(
                "path", f.path(), "size", f.size(), "githubUrl", blob(p, sha, f.path()))).toList();
        return Map.of("commitSha", sha, "truncated", tree.truncated(), "files", files,
                "githubUrl", web() + "/" + p.fullName() + "/tree/" + sha);
    }

    /** One file's content (up to 1 MB). */
    @GetMapping("/file")
    public Map<String, Object> file(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                    @RequestParam String path, @RequestParam String ref, HttpServletRequest req) {
        Project p = owned(user, id);
        if (path.contains("..") || path.startsWith("/") || !ref.matches("[0-9a-f]{40}")) {
            throw ApiError.badRequest("Invalid path or commit");
        }
        String content = github.file(p.repoOwner(), p.repoName(), path, ref, session.githubToken(req));
        return Map.of("path", path, "commitSha", ref, "content", content, "githubUrl", blob(p, ref, path),
                "blameUrl", web() + "/" + p.fullName() + "/blame/" + ref + "/" + path);
    }

    /** The test suite: every test class file, with a GitHub link and how often TestPilot selected it. */
    @GetMapping("/tests")
    public Map<String, Object> tests(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                     @RequestParam(required = false) String ref, HttpServletRequest req) {
        Project p = owned(user, id);
        String token = session.githubToken(req);
        String sha = resolve(p, ref, token);
        Map<String, Object[]> counts = updates.selectionCounts(p.id());
        List<Map<String, Object>> tests = new ArrayList<>();
        for (GitHubClient.TreeEntry f : github.tree(p.repoOwner(), p.repoName(), sha, token).files()) {
            if (!TEST_FILE.matcher(f.path()).matches()) {
                continue;
            }
            String cls = className(f.path());
            Object[] c = counts.getOrDefault(cls, new Object[] {0L, null});
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("testClass", cls);
            m.put("path", f.path());
            m.put("githubUrl", blob(p, sha, f.path()));
            m.put("timesSelected", c[0]);
            m.put("lastSelectedAt", c[1]);
            tests.add(m);
        }
        return Map.of("commitSha", sha, "tests", tests);
    }

    private String resolve(Project p, String ref, String token) {
        if (ref != null && ref.matches("[0-9a-f]{40}")) {
            return ref;
        }
        String latest = updates.latestSha(p.id()).orElse(null);
        return latest != null ? latest : github.commitSha(p.repoOwner(), p.repoName(), p.defaultBranch(), token);
    }

    static String className(String path) {
        String p = path.replaceAll("^.*?src/test/(java|kotlin)/", "");
        return p.replaceAll("\\.java$", "").replace('/', '.');
    }

    private String blob(Project p, String sha, String path) {
        return web() + "/" + p.fullName() + "/blob/" + sha + "/" + path;
    }

    private String web() {
        return props.github().webUrl().replaceAll("/+$", "");
    }

    private Project owned(AppUser user, long id) {
        return projects.findForOwner(id, user.id()).orElseThrow(() -> ApiError.notFound("Project"));
    }
}
