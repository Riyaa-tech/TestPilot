package io.testpilot.backend.user;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;

/**
 * Puts a user into the HTTP session after GitHub sign-in, and reads GitHub tokens of the current
 * session. GitHub tokens live only in the session: they are never written to the database.
 */
@Component
public class SessionLogin {

    /** Sign-in: who the user is, and their public repositories. */
    public static final String REGISTRATION = "github";
    /** Asked only to install the TestPilot workflow in a repository; the token is used once. */
    public static final String INSTALL_REGISTRATION = "github-install";

    private final SecurityContextRepository contexts = new HttpSessionSecurityContextRepository();
    private final OAuth2AuthorizedClientRepository clients = new HttpSessionOAuth2AuthorizedClientRepository();

    public OAuth2AuthorizedClientRepository clients() {
        return clients;
    }

    public void signIn(AppUser user, HttpServletRequest req, HttpServletResponse res) {
        if (req.getSession(false) != null) {
            req.changeSessionId();   // no session fixation
        }
        Authentication auth = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, req, res);
    }

    /** The sign-in GitHub token of this session, or null. */
    public String githubToken(HttpServletRequest req) {
        return token(REGISTRATION, req);
    }

    public String token(String registration, HttpServletRequest req) {
        OAuth2AuthorizedClient client = clients.loadAuthorizedClient(registration, null, req);
        return client == null ? null : client.getAccessToken().getTokenValue();
    }

    /** Forgets a token of this session (the install token, once it has been used). */
    public void forget(String registration, HttpServletRequest req, HttpServletResponse res) {
        clients.removeAuthorizedClient(registration, null, req, res);
    }
}
