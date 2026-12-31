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
 * Puts a user into the HTTP session (after password or GitHub sign-in) and reads the GitHub token
 * of the current session. The GitHub token lives only in the session: it is never written to the
 * database.
 */
@Component
public class SessionLogin {

    public static final String REGISTRATION = "github";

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

    /** The GitHub access token of this session, or null if the user has not connected GitHub in it. */
    public String githubToken(HttpServletRequest req) {
        OAuth2AuthorizedClient client = clients.loadAuthorizedClient(REGISTRATION, null, req);
        return client == null ? null : client.getAccessToken().getTokenValue();
    }
}
