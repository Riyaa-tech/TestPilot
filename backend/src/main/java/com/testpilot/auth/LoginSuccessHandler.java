package com.testpilot.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

/**
 * After GitHub confirms who the person is: copy their repository access, then forget their
 * GitHub token. TestPilot never acts as the person, so it doesn't keep the token.
 *
 * <p>If GitHub can't be asked, the login fails (closed), rather than showing a dashboard built
 * on unknown access.
 */
@Component
public class LoginSuccessHandler implements AuthenticationSuccessHandler {

    private static final Logger log = LoggerFactory.getLogger(LoginSuccessHandler.class);

    private final OAuth2AuthorizedClientService clients;
    private final RepositoryAccessSync sync;

    public LoginSuccessHandler(OAuth2AuthorizedClientService clients, RepositoryAccessSync sync) {
        this.clients = clients;
        this.sync = sync;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException {
        OAuth2AuthenticationToken login = (OAuth2AuthenticationToken) authentication;
        String registration = login.getAuthorizedClientRegistrationId();
        OAuth2AuthorizedClient client = clients.loadAuthorizedClient(registration, login.getName());
        try {
            OAuth2User user = login.getPrincipal();
            sync.sync(new RepositoryAccessSync.GitHubUser(githubId(user), user.getAttribute("login"),
                                                          user.getAttribute("avatar_url")),
                      client.getAccessToken().getTokenValue());
            response.sendRedirect("/");
        } catch (RuntimeException e) {
            log.warn("Login stopped: could not read repository access from GitHub ({})",
                     e.getClass().getSimpleName());
            SecurityContextHolder.clearContext();
            var session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            response.sendRedirect("/?login=failed");
        } finally {
            clients.removeAuthorizedClient(registration, login.getName());
        }
    }

    /** GitHub's numeric user id: stable, unlike the login name, which can be changed. */
    public static long githubId(OAuth2User user) {
        Object id = user.getAttribute("id");
        if (id instanceof Number n) {
            return n.longValue();
        }
        return Long.parseLong(String.valueOf(id));
    }
}
