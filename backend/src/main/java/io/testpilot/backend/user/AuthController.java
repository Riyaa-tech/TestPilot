package io.testpilot.backend.user;

import io.testpilot.backend.config.ApiError;
import io.testpilot.backend.config.TestPilotProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Accounts: register with username, email and password; sign in with username (or email) and
 * password; or sign in with GitHub (OAuth, handled by Spring Security, see SecurityConfig).
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record RegisterRequest(
            @NotBlank @Size(min = 3, max = 40) @Pattern(regexp = "[A-Za-z0-9_.-]+",
                    message = "may contain letters, digits, '.', '_' and '-'") String username,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 8, max = 72) String password) {
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final AuthenticationManager authManager;
    private final SessionLogin sessionLogin;
    private final TestPilotProperties props;

    public AuthController(UserRepository users, PasswordEncoder encoder, AuthenticationManager authManager,
                          SessionLogin sessionLogin, TestPilotProperties props) {
        this.users = users;
        this.encoder = encoder;
        this.authManager = authManager;
        this.sessionLogin = sessionLogin;
        this.props = props;
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(@Valid @RequestBody RegisterRequest r, HttpServletRequest req,
                                                        HttpServletResponse res) {
        if (users.usernameTaken(r.username())) {
            throw ApiError.conflict("That username is already taken.");
        }
        if (users.emailTaken(r.email())) {
            throw ApiError.conflict("An account with that email already exists.");
        }
        AppUser user = users.create(r.username(), r.email(), encoder.encode(r.password()), null, null);
        sessionLogin.signIn(user, req, res);
        return ResponseEntity.status(HttpStatus.CREATED).body(view(user));
    }

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginRequest r, HttpServletRequest req, HttpServletResponse res) {
        Authentication auth;
        try {
            auth = authManager.authenticate(new UsernamePasswordAuthenticationToken(r.username(), r.password()));
        } catch (AuthenticationException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong username or password.");
        }
        AppUser user = (AppUser) auth.getPrincipal();
        sessionLogin.signIn(user, req, res);
        return view(user);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest req, HttpServletResponse res, Authentication auth) {
        new SecurityContextLogoutHandler().logout(req, res, auth);
        return ResponseEntity.noContent().build();
    }

    /** The signed-in user, or 401. */
    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal AppUser principal, HttpServletRequest req) {
        AppUser user = users.findById(principal.id()).orElseThrow(() -> ApiError.notFound("User"));
        Map<String, Object> view = view(user);
        view.put("githubTokenInSession", sessionLogin.githubToken(req) != null);
        return view;
    }

    /** Public: tells the login page whether "Sign in with GitHub" is available. */
    @GetMapping("/options")
    public Map<String, Object> options() {
        return Map.of("githubLogin", props.github().loginEnabled());
    }

    static Map<String, Object> view(AppUser u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.id());
        m.put("username", u.username());
        m.put("email", u.email());
        m.put("githubLogin", u.githubLogin());
        m.put("hasPassword", u.passwordHash() != null);
        return m;
    }
}
