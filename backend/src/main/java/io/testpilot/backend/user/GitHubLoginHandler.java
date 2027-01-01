package io.testpilot.backend.user;

import io.testpilot.backend.config.TestPilotProperties;
import io.testpilot.backend.project.ProjectRepository;
import io.testpilot.backend.workflow.WorkflowController;
import io.testpilot.backend.workflow.WorkflowController.PendingInstall;
import io.testpilot.backend.workflow.WorkflowInstaller;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * After GitHub has authorized the user:
 * <ul>
 *   <li>sign-in: finds the TestPilot user with that GitHub account, or creates one, and signs them in;</li>
 *   <li>workflow installation: checks it is the same GitHub account as the signed-in user, installs
 *       the workflow with the token, and forgets the token straight away.</li>
 * </ul>
 */
@Component
public class GitHubLoginHandler implements AuthenticationSuccessHandler {

    private final UserRepository users;
    private final SessionLogin sessionLogin;
    private final TestPilotProperties props;
    private final ProjectRepository projects;
    private final WorkflowInstaller installer;

    public GitHubLoginHandler(UserRepository users, SessionLogin sessionLogin, TestPilotProperties props,
                              ProjectRepository projects, WorkflowInstaller installer) {
        this.users = users;
        this.sessionLogin = sessionLogin;
        this.props = props;
        this.projects = projects;
        this.installer = installer;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest req, HttpServletResponse res, Authentication auth)
            throws IOException {
        OAuth2User gh = (OAuth2User) auth.getPrincipal();
        long githubId = ((Number) gh.getAttributes().get("id")).longValue();
        String login = String.valueOf(gh.getAttributes().get("login"));
        String registration = auth instanceof OAuth2AuthenticationToken t ? t.getAuthorizedClientRegistrationId()
                : SessionLogin.REGISTRATION;
        HttpSession session = req.getSession();
        Object pending = session.getAttribute(WorkflowController.PENDING);
        session.removeAttribute(WorkflowController.PENDING);

        if (SessionLogin.INSTALL_REGISTRATION.equals(registration)) {
            installWorkflow(pending instanceof PendingInstall p ? p : null, githubId, req, res);
            return;
        }
        AppUser user = users.findByGithubId(githubId)
                .map(u -> login.equals(u.githubLogin()) ? u : users.updateGithubLogin(u.id(), login))
                .orElseGet(() -> users.create(freeUsername(login), emailOf(gh, login, githubId), githubId, login));
        sessionLogin.signIn(user, req, res);
        res.sendRedirect(props.frontendUrl() + "/projects");
    }

    private void installWorkflow(PendingInstall pending, long githubId, HttpServletRequest req,
                                 HttpServletResponse res) throws IOException {
        try {
            AppUser user = pending == null ? null : users.findById(pending.userId()).orElse(null);
            if (user == null) {   // no installation was asked for in this session: start over
                sessionLogin.forget(SessionLogin.INSTALL_REGISTRATION, req, res);
                new SecurityContextLogoutHandler().logout(req, res, null);
                res.sendRedirect(props.frontendUrl() + "/login");
                return;
            }
            // Whatever happens next, the session belongs to the TestPilot user again.
            sessionLogin.signIn(user, req, res);
            String back = props.frontendUrl() + "/projects/" + pending.projectId() + "?tab=setup&workflow=";
            var project = projects.findForOwner(pending.projectId(), user.id()).orElse(null);
            if (project == null) {
                res.sendRedirect(props.frontendUrl() + "/projects");
            } else if (user.githubId() == null || user.githubId() != githubId) {
                res.sendRedirect(back + "error&reason=wrong-account");
            } else {
                try {
                    var result = installer.install(project, pending.mode(),
                            sessionLogin.token(SessionLogin.INSTALL_REGISTRATION, req));
                    res.sendRedirect(back + (result.status().equals("PULL_REQUEST") ? "pr" : "installed"));
                } catch (WorkflowInstaller.InstallException e) {
                    res.sendRedirect(back + "error&reason=" + URLEncoder.encode(e.code(), StandardCharsets.UTF_8));
                }
            }
        } finally {
            sessionLogin.forget(SessionLogin.INSTALL_REGISTRATION, req, res);
        }
    }

    private String freeUsername(String login) {
        String base = login.replaceAll("[^A-Za-z0-9_.-]", "-");
        String name = base;
        for (int i = 2; users.usernameTaken(name); i++) {
            name = base + "-" + i;
        }
        return name;
    }

    private String emailOf(OAuth2User gh, String login, long id) {
        Object email = gh.getAttributes().get("email");
        if (email instanceof String e && !e.isBlank() && !users.emailTaken(e)) {
            return e;
        }
        return id + "+" + login + "@users.noreply.github.com";
    }
}
