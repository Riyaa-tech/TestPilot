package io.testpilot.backend;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.testpilot.backend.user.GitHubLoginHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

import static io.testpilot.backend.Api.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The installed workflow authenticates with a GitHub Actions OIDC token instead of a secret.
 *
 * <p>GitHub signs real tokens with its own key. Here the tokens are signed with a key made for the
 * test, and the app is given a decoder that trusts that key, so this tests TestPilot's own rules
 * (issuer, audience, expiry, repository, shared projects). CI additionally sends a real GitHub
 * token through the running system (e2e/run_local.py).</p>
 */
@SpringBootTest(properties = {"testpilot.ml.url=http://localhost:1", "testpilot.public-url=https://testpilot.example.com"})
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, ActionOidcIntegrationTest.TestKey.class})
class ActionOidcIntegrationTest {

    static final String ISSUER = "https://token.actions.githubusercontent.com";
    static final String AUDIENCE = "https://testpilot.example.com";
    static final String REPO = "testpilot-synthetic/shopwave";
    static KeyPair key;

    @TestConfiguration
    static class TestKey {
        @Bean
        @Primary
        JwtDecoder testOidcDecoder() {
            return NimbusJwtDecoder.withPublicKey((RSAPublicKey) key.getPublic()).build();
        }
    }

    @BeforeAll
    static void makeKey() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        key = g.generateKeyPair();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    GitHubLoginHandler handler;

    static String token(String issuer, String audience, String repository, Instant expires) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject("repo:" + repository + ":ref:refs/heads/main")
                .claim("repository", repository).claim("ref", "refs/heads/main").claim("event_name", "push")
                .issueTime(Date.from(expires.minusSeconds(300))).expirationTime(Date.from(expires)).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        jwt.sign(new RSASSASigner(key.getPrivate()));
        return jwt.serialize();
    }

    static String valid(String repository) throws Exception {
        return token(ISSUER, AUDIENCE, repository, Instant.now().plusSeconds(300));
    }

    long project(MockHttpSession session) throws Exception {
        return Api.body(mvc.perform(post("/api/projects").session(session).with(csrf()).contentType("application/json")
                        .content(JSON.writeValueAsString(Map.of("name", "Shopwave", "repositoryUrl", REPO))))
                .andExpect(status().isCreated()).andReturn()).get("id").asLong();
    }

    ResultActions send(String bearer, JsonNode record) throws Exception {
        return mvc.perform(post("/api/actions/updates").header("Authorization", "Bearer " + bearer)
                .contentType("application/json").content(JSON.writeValueAsString(record)));
    }

    @Test
    void oidcTokenReportsToEveryProjectOfTheRepository() throws Exception {
        MockHttpSession asha = Api.signIn(handler, "asha");
        MockHttpSession omar = Api.signIn(handler, "omar");
        long ashaProject = project(asha);
        long omarProject = project(omar);

        JsonNode record = UpdateFlowIntegrationTest.first("MODIFY_METHOD").get("record");
        JsonNode answer = Api.body(send(valid(REPO), record).andExpect(status().isOk()).andReturn());
        assertThat(answer.get("mode").asString()).isIn("SELECTIVE", "EXPANDED", "FULL");
        long updateId = answer.get("updateId").asLong();

        mvc.perform(post("/api/actions/updates/" + updateId + "/results").header("Authorization", "Bearer " + valid(REPO))
                        .contentType("application/json").content("""
                                {"mode":"EXPANDED","classes":[{"testClass":"a.BTest","tests":3,"failures":0,"errors":0,\
                                "skipped":0,"timeMs":20}]}"""))
                .andExpect(status().isOk());

        for (var p : new Object[][] {{asha, ashaProject}, {omar, omarProject}}) {
            JsonNode history = Api.body(mvc.perform(get("/api/projects/" + p[1] + "/updates")
                    .session((MockHttpSession) p[0])).andExpect(status().isOk()).andReturn());
            assertThat(history.size()).isEqualTo(1);
            assertThat(history.get(0).get("afterSha").asString()).isEqualTo(record.get("after").asString());
            assertThat(history.get(0).get("results").get("tests").asInt()).isEqualTo(3);
        }
    }

    @Test
    void badTokensAreRefused() throws Exception {
        project(Api.signIn(handler, "lena"));
        JsonNode record = UpdateFlowIntegrationTest.first("TEST_ONLY").get("record");
        Instant later = Instant.now().plusSeconds(300);
        send(token("https://evil.example.com", AUDIENCE, REPO, later), record).andExpect(status().isUnauthorized());
        send(token(ISSUER, "https://other-testpilot.example.com", REPO, later), record).andExpect(status().isUnauthorized());
        send(token(ISSUER, AUDIENCE, REPO, Instant.now().minusSeconds(600)), record).andExpect(status().isUnauthorized());
        send("eyJhbGciOiJSUzI1NiJ9.eyJmb28iOiJiYXIifQ.c2lnbmF0dXJl", record).andExpect(status().isUnauthorized());
        send("something-else", record).andExpect(status().isUnauthorized());
        // A valid token for a repository with no TestPilot project.
        send(valid("someone/unknown"), record).andExpect(status().isNotFound());
        // A valid token for this repository cannot report an update for another one.
        ObjectNode other = (ObjectNode) record.deepCopy();
        other.put("repository", "someone/else");
        send(valid(REPO), other).andExpect(status().isForbidden());
    }
}
