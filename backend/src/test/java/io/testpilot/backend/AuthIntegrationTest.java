package io.testpilot.backend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static io.testpilot.backend.Api.JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "testpilot.ml.url=http://localhost:1")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class AuthIntegrationTest {

    @Autowired
    MockMvc mvc;

    String json(Object o) {
        return JSON.writeValueAsString(o);
    }

    @Test
    void registerSignInSignOut() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/auth/register").session(session).with(csrf()).contentType("application/json")
                        .content(json(Map.of("username", "asha", "email", "asha@example.com", "password", "s3cret-pass"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("asha"))
                .andExpect(jsonPath("$.hasPassword").value(true));
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("asha@example.com"))
                .andExpect(jsonPath("$.githubTokenInSession").value(false));

        mvc.perform(post("/api/auth/logout").session(session).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());

        MockHttpSession again = new MockHttpSession();
        mvc.perform(post("/api/auth/login").session(again).with(csrf()).contentType("application/json")
                        .content(json(Map.of("username", "asha@example.com", "password", "s3cret-pass"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value("asha"));
        mvc.perform(get("/api/projects").session(again)).andExpect(status().isOk());
    }

    @Test
    void wrongPasswordAndDuplicatesAreRefused() throws Exception {
        Api.register(mvc, "daniel");
        mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
                        .content(json(Map.of("username", "daniel", "password", "not-the-password"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Wrong username or password."));
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json")
                        .content(json(Map.of("username", "Daniel", "email", "other@example.com", "password", "long-enough"))))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json")
                        .content(json(Map.of("username", "x", "email", "not-an-email", "password", "short"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void dashboardApiNeedsSignInAndCsrf() throws Exception {
        mvc.perform(get("/api/projects")).andExpect(status().isUnauthorized());
        MockHttpSession session = Api.register(mvc, "mei");
        mvc.perform(post("/api/projects").session(session).contentType("application/json")
                        .content(json(Map.of("name", "Shop", "repositoryUrl", "mei/shop"))))
                .andExpect(status().isForbidden());   // no CSRF token
        mvc.perform(get("/api/auth/options")).andExpect(status().isOk())
                .andExpect(jsonPath("$.githubLogin").value(false));
    }
}
