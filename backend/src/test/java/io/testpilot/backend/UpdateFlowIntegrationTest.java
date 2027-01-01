package io.testpilot.backend;

import io.testpilot.analyzer.features.TestFeatures;
import io.testpilot.backend.update.MlScorer;
import io.testpilot.backend.update.UpdateEvents;
import io.testpilot.backend.user.GitHubLoginHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

import static io.testpilot.backend.Api.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The GitHub Action flow end to end inside the backend, with real update records from the
 * synthetic dataset (datasets/data/shopwave.jsonl.gz): record in, selection out, history stored.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class UpdateFlowIntegrationTest {

    static final Path DATA = Path.of("../datasets/data/shopwave.jsonl.gz");

    @Autowired
    MockMvc mvc;

    @Autowired
    GitHubLoginHandler handler;

    @MockitoBean
    MlScorer ml;

    @MockitoSpyBean
    UpdateEvents events;

    MockHttpSession session;
    long projectId;
    String token;

    @BeforeEach
    void setUp() throws Exception {
        session = Api.signIn(handler, "user" + System.nanoTime() % 1_000_000_000);
        JsonNode p = Api.body(mvc.perform(post("/api/projects").session(session).with(csrf())
                        .contentType("application/json")
                        .content(JSON.writeValueAsString(Map.of("name", "Shopwave",
                                "repositoryUrl", "https://github.com/testpilot-synthetic/shopwave.git"))))
                .andExpect(status().isCreated()).andReturn());
        projectId = p.get("id").asLong();
        token = p.get("token").asString();
        assertThat(token).startsWith("tp_");
        assertThat(p.get("repository").asString()).isEqualTo("testpilot-synthetic/shopwave");
        when(ml.version()).thenReturn("stub-model");
    }

    static Map<String, JsonNode> rows() throws Exception {
        Map<String, JsonNode> rows = new HashMap<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(DATA)), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                JsonNode n = JSON.readTree(line);
                rows.put(n.get("id").asString(), n);
            }
        }
        return rows;
    }

    static JsonNode first(String changeType) throws Exception {
        return rows().values().stream().filter(r -> r.get("changeType").asString().equals(changeType))
                .sorted(java.util.Comparator.comparing(r -> r.get("id").asString())).findFirst().orElseThrow();
    }

    JsonNode send(JsonNode record) throws Exception {
        return Api.body(mvc.perform(post("/api/actions/updates").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(JSON.writeValueAsString(record)))
                .andExpect(status().isOk()).andReturn());
    }

    @Test
    void confidentModelSelectsTheAffectedTestsAndHistoryKeepsThem() throws Exception {
        when(ml.score(any())).thenAnswer(inv -> {
            Map<String, Double> scores = new HashMap<>();
            for (TestFeatures t : inv.<Collection<TestFeatures>>getArgument(0)) {
                scores.put(t.testClass(), t.get("reaches_changed_method_caller") > 0 ? 0.92 : 0.01);
            }
            return scores;
        });
        JsonNode row = first("MODIFY_METHOD");
        JsonNode answer = send(row.get("record"));
        assertThat(answer.get("mode").asString()).isIn("SELECTIVE", "EXPANDED");
        Set<String> selected = new HashSet<>();
        answer.get("tests").forEach(t -> selected.add(t.get("testClass").asString()));
        Set<String> affected = new HashSet<>();
        row.get("groundTruth").get("affectedTests").forEach(t -> affected.add(t.asString()));
        assertThat(selected).containsAll(affected);
        assertThat(selected.size()).isLessThan(answer.get("totalTests").asInt());
        assertThat(answer.get("tests").get(0).get("confidence").asDouble()).isEqualTo(0.92);
        long updateId = answer.get("updateId").asLong();
        verify(events).publish(anyLong(), contains("\"updateId\":" + updateId));

        // The Action reports results; the dashboard sees the update, its selection and results.
        mvc.perform(post("/api/actions/updates/" + updateId + "/results").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content("""
                                {"mode": "SELECTIVE", "classes": [{"testClass": "%s", "tests": 3, "failures": 0,
                                  "errors": 0, "skipped": 0, "timeMs": 120}]}""".formatted(selected.iterator().next())))
                .andExpect(status().isOk());
        mvc.perform(get("/api/projects/" + projectId + "/updates").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(updateId))
                .andExpect(jsonPath("$[0].afterSha").value(row.get("record").get("after").asString()))
                .andExpect(jsonPath("$[0].commits[0].message").exists())
                .andExpect(jsonPath("$[0].changedFiles[0].path").exists())
                .andExpect(jsonPath("$[0].selection.selectedCount").value(selected.size()))
                .andExpect(jsonPath("$[0].selection.tests[0].reason").exists())
                .andExpect(jsonPath("$[0].selection.modelVersion").value("stub-model"))
                .andExpect(jsonPath("$[0].results.tests").value(3));
        mvc.perform(get("/api/projects").session(session))
                .andExpect(jsonPath("$[0].updateCount").value(1));
    }

    @Test
    void modelDownFallsBackToDependencyAnalysis() throws Exception {
        when(ml.score(any())).thenThrow(new IllegalStateException("ML service unreachable"));
        JsonNode answer = send(first("MODIFY_METHOD").get("record"));
        assertThat(answer.get("mode").asString()).isEqualTo("EXPANDED");
        assertThat(answer.get("reason").asString()).contains("ML model unavailable");
        assertThat(answer.get("tests").size()).isPositive();
    }

    @Test
    void buildChangeRunsEverythingAndDocsRunNothing() throws Exception {
        when(ml.score(any())).thenReturn(Map.of());
        JsonNode build = send(first("BUILD_CHANGE").get("record"));
        assertThat(build.get("mode").asString()).isEqualTo("FULL");
        assertThat(build.get("tests").size()).isEqualTo(build.get("totalTests").asInt());
        JsonNode docs = rows().values().stream()
                .filter(r -> r.get("changeType").asString().equals("DOCS_ONLY")).findFirst().orElseThrow();
        assertThat(send(docs.get("record")).get("mode").asString()).isEqualTo("NONE");
    }

    @Test
    void tokenAndRepositoryAreChecked() throws Exception {
        JsonNode record = first("MODIFY_METHOD").get("record");
        mvc.perform(post("/api/actions/updates").contentType("application/json").content(JSON.writeValueAsString(record)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/actions/updates").header("Authorization", "Bearer tp_wrong")
                        .contentType("application/json").content(JSON.writeValueAsString(record)))
                .andExpect(status().isUnauthorized());
        ObjectNode other = (ObjectNode) record.deepCopy();
        other.put("repository", "someone/else");
        mvc.perform(post("/api/actions/updates").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(JSON.writeValueAsString(other)))
                .andExpect(status().isForbidden());
        ObjectNode badSha = (ObjectNode) record.deepCopy();
        badSha.put("after", "main; rm -rf /");
        mvc.perform(post("/api/actions/updates").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(JSON.writeValueAsString(badSha)))
                .andExpect(status().isBadRequest());
        // Another user can't see this project.
        MockHttpSession stranger = Api.signIn(handler, "stranger" + System.nanoTime() % 1_000_000);
        mvc.perform(get("/api/projects/" + projectId + "/updates").session(stranger)).andExpect(status().isNotFound());
    }

    @Test
    void rotatingTheTokenRevokesTheOldOne() throws Exception {
        when(ml.score(any())).thenReturn(Map.of());
        String fresh = Api.body(mvc.perform(post("/api/projects/" + projectId + "/token").session(session).with(csrf()))
                .andExpect(status().isOk()).andReturn()).get("token").asString();
        JsonNode record = first("TEST_ONLY").get("record");
        mvc.perform(post("/api/actions/updates").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(JSON.writeValueAsString(record)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/actions/updates").header("Authorization", "Bearer " + fresh)
                        .contentType("application/json").content(JSON.writeValueAsString(record)))
                .andExpect(status().isOk());
        long latest = Api.body(mvc.perform(get("/api/projects/" + projectId + "/updates").session(session)).andReturn())
                .get(0).get("id").asLong();
        verify(events).publish(anyLong(), eq("{\"type\":\"update\",\"projectId\":" + projectId
                + ",\"updateId\":" + latest + ",\"mode\":\"SELECTIVE\"}"));
    }
}
