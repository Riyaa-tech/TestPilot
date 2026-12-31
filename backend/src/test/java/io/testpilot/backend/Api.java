package io.testpilot.backend;

import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Small helpers for MockMvc calls that a signed-in dashboard user makes. */
public final class Api {

    public static final JsonMapper JSON = JsonMapper.builder().build();

    private Api() {
    }

    public static MockHttpSession register(MockMvc mvc, String username) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/auth/register").session(session).with(csrf()).contentType("application/json")
                        .content(JSON.writeValueAsString(Map.of("username", username, "email", username + "@example.com",
                                "password", "correct horse battery"))))
                .andReturn();
        return session;
    }

    public static JsonNode body(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString());
    }
}
