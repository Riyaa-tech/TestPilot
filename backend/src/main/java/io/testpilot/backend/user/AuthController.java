package io.testpilot.backend.user;

import io.testpilot.backend.config.ApiError;
import io.testpilot.backend.config.TestPilotProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The signed-in user. Signing in is only with GitHub ({@code /oauth2/authorization/github},
 * handled by Spring Security and {@link GitHubLoginHandler}); there are no TestPilot passwords.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository users;
    private final TestPilotProperties props;

    public AuthController(UserRepository users, TestPilotProperties props) {
        this.users = users;
        this.props = props;
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest req, HttpServletResponse res, Authentication auth) {
        new SecurityContextLogoutHandler().logout(req, res, auth);
        return ResponseEntity.noContent().build();
    }

    /** The signed-in user, or 401. */
    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal AppUser principal) {
        AppUser u = users.findById(principal.id()).orElseThrow(() -> ApiError.notFound("User"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.id());
        m.put("username", u.username());
        m.put("email", u.email());
        m.put("githubLogin", u.githubLogin());
        return m;
    }

    /** Public: tells the sign-in page whether a GitHub OAuth App is configured. */
    @GetMapping("/options")
    public Map<String, Object> options() {
        return Map.of("githubLogin", props.github().loginEnabled());
    }
}
