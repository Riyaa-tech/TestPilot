package io.testpilot.backend;

import io.testpilot.backend.user.GitHubLoginHandler;
import io.testpilot.backend.user.SessionLogin;
import io.testpilot.backend.workflow.WorkflowController;
import io.testpilot.backend.workflow.WorkflowInstaller;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static io.testpilot.backend.Api.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Sign-in is only with GitHub; the workflow installation asks GitHub for more access only when used. */
@SpringBootTest(properties = {"testpilot.ml.url=http://localhost:1", "testpilot.github.client-id=test-client",
        "testpilot.github.client-secret=test-secret", "testpilot.public-url=https://testpilot.example.com",
        "testpilot.frontend-url=https://testpilot.example.com"})
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class GitHubSignInIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    GitHubLoginHandler handler;

    @Test
    void signInWithGitHubCreatesTheUserOnceAndKeepsTheLoginUpToDate() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockHttpSession session = Api.gitHubCallback(handler, new MockHttpSession(), SessionLogin.REGISTRATION, 424242L,
                "asha-dev", res);
        assertThat(res.getRedirectedUrl()).isEqualTo("https://testpilot.example.com/projects");
        long id = Api.body(mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("asha-dev"))
                .andExpect(jsonPath("$.githubLogin").value("asha-dev"))
                .andExpect(jsonPath("$.email").value("424242+asha-dev@users.noreply.github.com"))
                .andReturn()).get("id").asLong();

        // Renamed on GitHub: same GitHub id, so the same TestPilot user.
        MockHttpSession again = Api.gitHubCallback(handler, new MockHttpSession(), SessionLogin.REGISTRATION, 424242L,
                "asha-renamed", null);
        mvc.perform(get("/api/auth/me").session(again))
                .andExpect(jsonPath("$.id").value(id)).andExpect(jsonPath("$.githubLogin").value("asha-renamed"));

        mvc.perform(post("/api/auth/logout").session(session).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void thereIsNoPasswordSignIn() throws Exception {
        for (String path : new String[] {"/api/auth/register", "/api/auth/login"}) {
            mvc.perform(post(path).with(csrf()).contentType("application/json")
                            .content(JSON.writeValueAsString(Map.of("username", "x", "password", "y"))))
                    .andExpect(status().isUnauthorized());
        }
        MockHttpSession session = Api.signIn(handler, "mei");
        mvc.perform(post("/api/auth/login").session(session).with(csrf()).contentType("application/json")
                .content("{}")).andExpect(status().isNotFound());
        mvc.perform(get("/api/auth/options")).andExpect(status().isOk()).andExpect(jsonPath("$.githubLogin").value(true));
    }

    @Test
    void dashboardNeedsSignInAndCsrf() throws Exception {
        mvc.perform(get("/api/projects")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        MockHttpSession session = Api.signIn(handler, "lena");
        mvc.perform(post("/api/projects").session(session).contentType("application/json")
                        .content(JSON.writeValueAsString(Map.of("name", "Shop", "repositoryUrl", "lena/shop"))))
                .andExpect(status().isForbidden());   // no CSRF token
    }

    @Test
    void signInAndInstallAskGitHubForDifferentScopes() throws Exception {
        String signIn = mvc.perform(get("/oauth2/authorization/github")).andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(signIn).startsWith("https://github.com/login/oauth/authorize?").contains("client_id=test-client")
                .contains("scope=read:user%20user:email")
                .contains("redirect_uri=https://testpilot.example.com/login/oauth2/code/github")
                .doesNotContain("code/github/install");
        String install = mvc.perform(get("/oauth2/authorization/github-install")).andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        // GitHub only returns to the OAuth App's callback URL or a path below it.
        assertThat(install).contains("scope=public_repo%20workflow")
                .contains("redirect_uri=https://testpilot.example.com/login/oauth2/code/github/install");
    }

    @Test
    void installRemembersTheRequestAndRefusesAnotherGitHubAccount() throws Exception {
        MockHttpSession session = Api.gitHubCallback(handler, new MockHttpSession(), SessionLogin.REGISTRATION, 515151L,
                "omar", null);
        long projectId = Api.body(mvc.perform(post("/api/projects").session(session).with(csrf())
                        .contentType("application/json")
                        .content(JSON.writeValueAsString(Map.of("name", "Shop", "repositoryUrl", "omar/shop"))))
                .andExpect(status().isCreated()).andReturn()).get("id").asLong();

        mvc.perform(get("/api/projects/" + projectId + "/workflow").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.path").value(".github/workflows/testpilot.yml"))
                .andExpect(jsonPath("$.problem").isEmpty());
        mvc.perform(get("/api/projects/" + projectId + "/workflow/install?mode=pr").session(session))
                .andExpect(redirectedUrl("/oauth2/authorization/github-install"));
        var pending = (WorkflowController.PendingInstall) session.getAttribute(WorkflowController.PENDING);
        assertThat(pending.mode()).isEqualTo(WorkflowInstaller.Mode.PULL_REQUEST);
        assertThat(pending.projectId()).isEqualTo(projectId);

        // GitHub authorized a different account than the signed-in one: nothing is installed.
        MockHttpServletResponse res = new MockHttpServletResponse();
        session = Api.gitHubCallback(handler, session, SessionLogin.INSTALL_REGISTRATION, 999L, "someone-else", res);
        assertThat(res.getRedirectedUrl())
                .isEqualTo("https://testpilot.example.com/projects/" + projectId + "?tab=setup&workflow=error&reason=wrong-account");
        mvc.perform(get("/api/auth/me").session(session)).andExpect(jsonPath("$.githubLogin").value("omar"));
        assertThat(session.getAttribute(WorkflowController.PENDING)).isNull();
        mvc.perform(get("/api/projects/" + projectId).session(session))
                .andExpect(jsonPath("$.workflowStatus").isEmpty());
    }

    @Test
    void installCallbackWithoutARequestSignsOut() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockHttpSession session = new MockHttpSession();
        Api.gitHubCallback(handler, session, SessionLogin.INSTALL_REGISTRATION, 777L, "nobody", res);
        assertThat(res.getRedirectedUrl()).isEqualTo("https://testpilot.example.com/login");
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void bothCallbacksAreHandledBySignIn() throws Exception {
        for (String path : new String[] {"/login/oauth2/code/github", "/login/oauth2/code/github/install"}) {
            // No sign-in was started in this session, so the callback fails: back to the login page.
            mvc.perform(get(path).param("code", "abc").param("state", "unknown"))
                    .andExpect(redirectedUrl("https://testpilot.example.com/login?error=github"));
        }
    }
}
