package io.testpilot.backend;

import io.testpilot.backend.user.GitHubLoginHandler;
import io.testpilot.backend.user.SessionLogin;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Small helpers for tests that act as a signed-in dashboard user. */
public final class Api {

    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AtomicLong GITHUB_IDS = new AtomicLong(System.nanoTime() % 1_000_000_000L);

    private Api() {
    }

    /**
     * Signs a user in the way the app does after GitHub has answered: Spring Security hands
     * {@link GitHubLoginHandler} the GitHub user ({@code id}, {@code login}, ...), and the handler
     * creates or finds the TestPilot user and puts it in the session. Returns that session.
     */
    public static MockHttpSession signIn(GitHubLoginHandler handler, String login) throws Exception {
        return gitHubCallback(handler, new MockHttpSession(), SessionLogin.REGISTRATION, GITHUB_IDS.incrementAndGet(),
                login, null);
    }

    public static MockHttpSession gitHubCallback(GitHubLoginHandler handler, MockHttpSession session,
                                                 String registration, long githubId, String login,
                                                 MockHttpServletResponse response) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/login/oauth2/code/" + registration);
        req.setSession(session);
        var authorities = List.of(new SimpleGrantedAuthority("OAUTH2_USER"));
        var user = new DefaultOAuth2User(authorities, Map.of("id", githubId, "login", login), "id");
        handler.onAuthenticationSuccess(req, response == null ? new MockHttpServletResponse() : response,
                new OAuth2AuthenticationToken(user, authorities, registration));
        SecurityContextHolder.clearContext();
        return (MockHttpSession) req.getSession();
    }

    public static JsonNode body(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString());
    }
}
