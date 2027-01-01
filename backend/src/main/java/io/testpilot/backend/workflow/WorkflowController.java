package io.testpilot.backend.workflow;

import io.testpilot.backend.config.ApiError;
import io.testpilot.backend.config.TestPilotProperties;
import io.testpilot.backend.project.ProjectRepository;
import io.testpilot.backend.user.AppUser;
import io.testpilot.backend.user.SessionLogin;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * "Install workflow": asks GitHub for permission to write the workflow file (only now, not at
 * sign-in), then {@link io.testpilot.backend.user.GitHubLoginHandler} installs it and forgets the token.
 */
@RestController
public class WorkflowController {

    /** Session attribute: the installation the user asked for, waiting for GitHub's authorization. */
    public static final String PENDING = "testpilot.pendingInstall";

    public record PendingInstall(long userId, long projectId, WorkflowInstaller.Mode mode) implements Serializable {
    }

    private final ProjectRepository projects;
    private final WorkflowFile workflow;
    private final TestPilotProperties props;

    public WorkflowController(ProjectRepository projects, WorkflowFile workflow, TestPilotProperties props) {
        this.projects = projects;
        this.workflow = workflow;
        this.props = props;
    }

    /** What would be installed, and whether it can be. */
    @GetMapping("/api/projects/{id}/workflow")
    public Map<String, Object> preview(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        projects.findForOwner(id, user.id()).orElseThrow(() -> ApiError.notFound("Project"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("path", WorkflowFile.PATH);
        m.put("content", workflow.content());
        m.put("problem", workflow.problem());
        m.put("scopes", props.github().installScopes());
        return m;
    }

    /** Browser navigation (not fetch): remembers the request and sends the user to GitHub. */
    @GetMapping("/api/projects/{id}/workflow/install")
    public void install(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                        @RequestParam(defaultValue = "commit") String mode,
                        HttpServletRequest req, HttpServletResponse res) throws IOException {
        projects.findForOwner(id, user.id()).orElseThrow(() -> ApiError.notFound("Project"));
        String back = props.frontendUrl() + "/projects/" + id + "?tab=setup";
        if (workflow.problem() != null) {
            res.sendRedirect(back + "&workflow=error&reason=not-configured");
            return;
        }
        WorkflowInstaller.Mode m = "pr".equals(mode) ? WorkflowInstaller.Mode.PULL_REQUEST : WorkflowInstaller.Mode.COMMIT;
        req.getSession().setAttribute(PENDING, new PendingInstall(user.id(), id, m));
        res.sendRedirect("/oauth2/authorization/" + SessionLogin.INSTALL_REGISTRATION);
    }
}
