package io.testpilot.backend.user;

import io.testpilot.backend.config.TestPilotProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * After GitHub sign-in: links the GitHub account to the TestPilot user who asked to connect it, or
 * finds the user with that GitHub account, or creates one. Then signs that TestPilot user in.
 */
@Component
public class GitHubLoginHandler implements AuthenticationSuccessHandler {

    /** Session attribute set by /api/auth/github/connect: the user who is linking GitHub. */
    public static final String LINK_USER = "testpilot.linkUserId";

    private final UserRepository users;
    private final SessionLogin sessionLogin;
    private final TestPilotProperties props;

    public GitHubLoginHandler(UserRepository users, SessionLogin sessionLogin, TestPilotProperties props) {
        this.users = users;
        this.sessionLogin = sessionLogin;
        this.props = props;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest req, HttpServletResponse res, Authentication auth)
            throws IOException {
        OAuth2User gh = (OAuth2User) auth.getPrincipal();
        long githubId = ((Number) gh.getAttributes().get("id")).longValue();
        String login = String.valueOf(gh.getAttributes().get("login"));
        HttpSession session = req.getSession();
        Object linking = session.getAttribute(LINK_USER);
        session.removeAttribute(LINK_USER);

        AppUser user;
        var existing = users.findByGithubId(githubId);
        if (linking instanceof Long userId) {
            if (existing.isPresent() && existing.get().id() != userId) {
                res.sendRedirect(props.frontendUrl() + "/settings?error=github-linked-elsewhere");
                return;
            }
            user = users.linkGithub(userId, githubId, login);
        } else if (existing.isPresent()) {
            user = users.linkGithub(existing.get().id(), githubId, login);
        } else {
            user = users.create(freeUsername(login), emailOf(gh, login, githubId), null, githubId, login);
        }
        sessionLogin.signIn(user, req, res);
        res.sendRedirect(props.frontendUrl() + (linking != null ? "/settings?github=connected" : "/projects"));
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
