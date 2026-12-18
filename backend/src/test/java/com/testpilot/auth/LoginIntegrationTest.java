package com.testpilot.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testpilot.TestcontainersConfig;
import com.testpilot.github.FakeGitHub;
import com.testpilot.github.TestTokens;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;

/** "Sign in with GitHub" end to end, against a fake GitHub. */
@SpringBootTest(properties = "testpilot.jobs.scheduler-enabled=false")
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TestTokens.class})
class LoginIntegrationTest {

    static final FakeGitHub GITHUB = start();

    @DynamicPropertySource
    static void github(DynamicPropertyRegistry registry) throws IOException {
        registry.add("testpilot.github.api-url", GITHUB::url);
        registry.add("testpilot.github.app-client-id", () -> "Iv1.testclient");
        String keyPath = FakeGitHub.writePkcs8Pem(TestTokens.GITHUB_KEY).toString();
        registry.add("testpilot.github.private-key-path", () -> keyPath);
        registry.add("testpilot.login.client-secret", () -> "test-client-secret");
        registry.add("testpilot.login.github-web-url", GITHUB::url);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterAll
    static void stop() {
        GITHUB.close();
    }

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE installations, repositories, users, commits, selections RESTART IDENTITY CASCADE");
        long inst = jdbc.queryForObject("INSERT INTO installations (github_installation_id, account_login) "
                                        + "VALUES (77, 'demo-org') RETURNING id", Long.class);
        jdbc.update("INSERT INTO repositories (installation_id, github_repo_id, full_name) VALUES "
                    + "(?, 500, 'demo-org/bank'), (?, 600, 'demo-org/payroll'), (?, 700, 'demo-org/shop')",
                    inst, inst, inst);
        GITHUB.requests().clear();
        GITHUB.userApiDown = false;
        GITHUB.userRepositories.clear();
        // Asha may read bank, administer shop, and can't see payroll. Installation 99 belongs
        // to some other GitHub App: its repository 800 is unknown to TestPilot.
        GITHUB.userRepositories.put(77L, """
            [{"id":500,"full_name":"demo-org/bank","permissions":{"admin":false,"pull":true}},
             {"id":700,"full_name":"demo-org/shop","permissions":{"admin":true,"pull":true}}]""");
        GITHUB.userRepositories.put(99L, "[{\"id\":800,\"permissions\":{\"admin\":true}}]");
    }

    /** Clicks "Sign in", lets GitHub "approve", and returns the logged-in session. */
    private MvcResult signIn() throws Exception {
        MvcResult start = mvc.perform(get("/oauth2/authorization/github"))
            .andExpect(status().isFound()).andReturn();
        URI toGitHub = URI.create(start.getResponse().getRedirectedUrl());
        var query = UriComponentsBuilder.fromUri(toGitHub).build().getQueryParams();
        assertThat(toGitHub.toString()).startsWith(GITHUB.url() + "/login/oauth/authorize");
        assertThat(query.getFirst("client_id")).isEqualTo("Iv1.testclient");
        assertThat(query.getFirst("code_challenge_method")).isEqualTo("S256"); // PKCE

        MockHttpSession session = (MockHttpSession) start.getRequest().getSession(false);
        return mvc.perform(get("/login/oauth2/code/github").session(session)
                .param("code", "one-time-code")
                .param("state", URLDecoder.decode(query.getFirst("state"), StandardCharsets.UTF_8)))
            .andExpect(status().isFound()).andReturn();
    }

    @Test
    void signingInCopiesTheRepositoriesThePersonCanSeeOnGitHub() throws Exception {
        MvcResult done = signIn();
        assertThat(done.getResponse().getRedirectedUrl()).isEqualTo("/");
        MockHttpSession session = (MockHttpSession) done.getRequest().getSession(false);

        assertThat(jdbc.queryForList("""
                SELECT r.full_name || '=' || a.role FROM user_repo_access a
                JOIN repositories r ON r.id = a.repository_id JOIN users u ON u.id = a.user_id
                WHERE u.login = 'asha' ORDER BY 1""", String.class))
            .containsExactly("demo-org/bank=VIEWER", "demo-org/shop=ADMIN");

        mvc.perform(get("/api/v1/me").session(session))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.login").value("asha"))
            .andExpect(jsonPath("$.avatarUrl").value("https://avatars.example/asha"));
        mvc.perform(get("/api/v1/dashboard/repositories").session(session))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].fullName").value("demo-org/bank"));

        // The code was swapped with the App's secret (not in the browser) and the PKCE verifier,
        // and GitHub was asked with the person's own token.
        var tokenRequest = GITHUB.requests().stream()
            .filter(r -> r.path().equals("/login/oauth/access_token")).findFirst().orElseThrow();
        assertThat(tokenRequest.authorization()).startsWith("Basic ");
        assertThat(tokenRequest.body()).contains("code=one-time-code").contains("code_verifier=");
        assertThat(GITHUB.requests().stream().filter(r -> r.path().startsWith("/user/installations")))
            .allMatch(r -> ("Bearer " + FakeGitHub.USER_TOKEN).equals(r.authorization()));
    }

    @Test
    void signingInAgainReplacesOldAccess() throws Exception {
        signIn();
        GITHUB.userRepositories.put(77L, "[{\"id\":600,\"permissions\":{\"admin\":false}}]");

        signIn();

        assertThat(jdbc.queryForList("""
                SELECT r.full_name FROM user_repo_access a JOIN repositories r ON r.id = a.repository_id""",
                String.class)).containsExactly("demo-org/payroll");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Long.class)).isEqualTo(1);
    }

    @Test
    void ifGitHubCannotSayWhatThePersonMaySeeTheLoginFails() throws Exception {
        GITHUB.userApiDown = true;

        MvcResult done = signIn();

        assertThat(done.getResponse().getRedirectedUrl()).isEqualTo("/?login=failed");
        assertThat(done.getRequest().getSession(false)).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_repo_access", Long.class)).isZero();
    }

    @Test
    void aForgedStateIsRejected() throws Exception {
        MvcResult start = mvc.perform(get("/oauth2/authorization/github")).andReturn();
        MockHttpSession session = (MockHttpSession) start.getRequest().getSession(false);

        mvc.perform(get("/login/oauth2/code/github").session(session)
                .param("code", "one-time-code").param("state", "forged"))
            .andExpect(status().isFound())
            .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/?login=failed"));
        assertThat(GITHUB.requests()).noneMatch(r -> r.path().equals("/login/oauth/access_token"));
    }

    @Test
    void loggingOutNeedsTheCsrfTokenAndEndsTheSession() throws Exception {
        MockHttpSession session = (MockHttpSession) signIn().getRequest().getSession(false);
        MvcResult me = mvc.perform(get("/api/v1/me").session(session)).andReturn();
        Cookie csrf = Arrays.stream(me.getResponse().getCookies())
            .filter(c -> c.getName().equals("XSRF-TOKEN")).findFirst().orElseThrow();

        // A forged form from another site has the session cookie but not the token.
        mvc.perform(post("/api/v1/auth/logout").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/me").session(session)).andExpect(status().isOk());

        mvc.perform(post("/api/v1/auth/logout").session(session).cookie(csrf)
                .header("X-XSRF-TOKEN", csrf.getValue()))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void theSignInPageKnowsLoginIsOn() throws Exception {
        mvc.perform(get("/api/v1/auth/config"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.loginEnabled").value(true))
            .andExpect(jsonPath("$.loginUrl").value("/oauth2/authorization/github"));
    }

    @Test
    void theDashboardNeedsAPersonNotAWorkflowToken() throws Exception {
        mvc.perform(get("/api/v1/dashboard/repositories")).andExpect(status().isUnauthorized());
        String actionsToken = TestTokens.token(500, "a".repeat(40), 1, c -> { });
        mvc.perform(get("/api/v1/dashboard/repositories").header("Authorization", "Bearer " + actionsToken))
            .andExpect(status().isUnauthorized());
    }

    private static FakeGitHub start() {
        try {
            return new FakeGitHub();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
