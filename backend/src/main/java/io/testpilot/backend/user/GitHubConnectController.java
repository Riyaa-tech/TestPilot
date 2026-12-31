package io.testpilot.backend.user;

import io.testpilot.backend.config.TestPilotProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** "Connect GitHub" for a user who signed in with a password. */
@RestController
public class GitHubConnectController {

    private final TestPilotProperties props;

    public GitHubConnectController(TestPilotProperties props) {
        this.props = props;
    }

    @GetMapping("/api/auth/github/connect")
    public void connect(@AuthenticationPrincipal AppUser user, HttpServletRequest req, HttpServletResponse res)
            throws IOException {
        if (!props.github().loginEnabled()) {
            res.sendRedirect(props.frontendUrl() + "/settings?error=github-not-configured");
            return;
        }
        req.getSession().setAttribute(GitHubLoginHandler.LINK_USER, user.id());
        res.sendRedirect("/oauth2/authorization/" + SessionLogin.REGISTRATION);
    }
}
