package io.testpilot.backend.project;

import io.testpilot.backend.config.ApiError;
import io.testpilot.backend.config.TestPilotProperties;
import io.testpilot.backend.user.AppUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The signed-in user's projects. */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    /** https://github.com/owner/repo, https://github.com/owner/repo.git or owner/repo */
    private static final Pattern REPO = Pattern.compile(
            "^(?:https?://[^/]+/)?([A-Za-z0-9](?:[A-Za-z0-9-]{0,38}))/([A-Za-z0-9._-]{1,100}?)(?:\\.git)?/?$");

    public record CreateRequest(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 300) String repositoryUrl,
                                @Size(max = 255) String defaultBranch) {
    }

    private final ProjectRepository projects;
    private final TestPilotProperties props;

    public ProjectController(ProjectRepository projects, TestPilotProperties props) {
        this.projects = projects;
        this.props = props;
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal AppUser user) {
        Map<Long, Object[]> stats = projects.stats(user.id());
        return projects.listForOwner(user.id()).stream().map(p -> {
            Map<String, Object> v = view(p);
            Object[] s = stats.getOrDefault(p.id(), new Object[] {0L, null});
            v.put("updateCount", s[0]);
            v.put("lastUpdateAt", s[1]);
            return v;
        }).toList();
    }

    /**
     * Creates a project and returns its project token, shown only here (and on rotation). The token is
     * needed only for a manual setup; the workflow TestPilot installs authenticates with GitHub OIDC.
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@AuthenticationPrincipal AppUser user,
                                                      @Valid @RequestBody CreateRequest r) {
        Matcher m = REPO.matcher(r.repositoryUrl().trim());
        if (!m.matches()) {
            throw ApiError.badRequest("Enter the repository as https://github.com/owner/name or owner/name.");
        }
        if (projects.exists(user.id(), m.group(1), m.group(2))) {
            throw ApiError.conflict("You already have a project for " + m.group(1) + "/" + m.group(2) + ".");
        }
        String branch = r.defaultBranch() == null || r.defaultBranch().isBlank() ? "main" : r.defaultBranch().trim();
        String token = ProjectTokens.generate();
        Project p = projects.create(user.id(), r.name().trim(), m.group(1), m.group(2), branch, token);
        Map<String, Object> v = view(p);
        v.put("token", token);
        return ResponseEntity.status(HttpStatus.CREATED).body(v);
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return view(owned(user, id));
    }

    @PostMapping("/{id}/token")
    public Map<String, Object> rotate(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        Project p = owned(user, id);
        String token = ProjectTokens.generate();
        projects.rotateToken(p.id(), token);
        Map<String, Object> v = view(projects.find(p.id()).orElseThrow());
        v.put("token", token);
        return v;
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        projects.delete(owned(user, id).id());
        return ResponseEntity.noContent().build();
    }

    Project owned(AppUser user, long id) {
        return projects.findForOwner(id, user.id()).orElseThrow(() -> ApiError.notFound("Project"));
    }

    Map<String, Object> view(Project p) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", p.id());
        v.put("name", p.name());
        v.put("repository", p.fullName());
        v.put("repositoryUrl", props.github().webUrl().replaceAll("/+$", "") + "/" + p.fullName());
        v.put("defaultBranch", p.defaultBranch());
        v.put("tokenHint", "tp_..." + p.tokenHint());
        v.put("createdAt", p.createdAt() == null ? null : p.createdAt().toString());
        v.put("workflowStatus", p.workflowStatus());
        v.put("workflowUrl", p.workflowUrl());
        v.put("workflowUpdatedAt", p.workflowUpdatedAt() == null ? null : p.workflowUpdatedAt().toString());
        return v;
    }
}
