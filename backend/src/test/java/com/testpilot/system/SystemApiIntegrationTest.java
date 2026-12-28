package com.testpilot.system;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testpilot.TestcontainersConfig;
import com.testpilot.github.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TestTokens.class})
// Point at a port where nothing listens, so the ML service is guaranteed to be unreachable.
@TestPropertySource(properties = {
    "testpilot.ml-service.url=http://127.0.0.1:1",
    "testpilot.ml-service.timeout=500ms"
})
class SystemApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void infoReportsSchemaVersionAndMlServiceDownWithoutFailing() throws Exception {
        mockMvc.perform(get("/api/v1/system/info"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("TestPilot"))
            // Grows with every migration; it only has to be reported.
            .andExpect(jsonPath("$.schemaVersion").value(org.hamcrest.Matchers.matchesPattern("\\d+")))
            // The backend must keep working when the ML service is down (safe degradation).
            .andExpect(jsonPath("$.mlService.status").value("DOWN"))
            // Setup check: nothing configured in this test.
            .andExpect(jsonPath("$.github.appConfigured").value(false))
            .andExpect(jsonPath("$.github.webhookSecretConfigured").value(false))
            .andExpect(jsonPath("$.github.loginConfigured").value(false));
    }

    @Test
    void healthEndpointIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void unknownEndpointsAreDeniedByDefault() throws Exception {
        // Without credentials: 401 (log in first).
        mockMvc.perform(get("/api/v1/projects"))
            .andExpect(status().isUnauthorized());
        // An Actions token opens only the Action endpoints: elsewhere it counts for nothing.
        String token = TestTokens.token(500, "a".repeat(40), 1, c -> { });
        mockMvc.perform(get("/api/v1/projects").header("Authorization", "Bearer " + token))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void withoutAClientSecretLoginIsOffAndItsUrlIsDenied() throws Exception {
        mockMvc.perform(get("/api/v1/auth/config"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.loginEnabled").value(false));
        mockMvc.perform(get("/oauth2/authorization/github"))
            .andExpect(status().isUnauthorized());
    }
}
