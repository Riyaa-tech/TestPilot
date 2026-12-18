package com.testpilot.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testpilot.TestcontainersConfig;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@TestPropertySource(properties = {
    "testpilot.github.webhook-secret=test-secret",
    "testpilot.github.max-webhook-bytes=4096"
})
class WebhookIntegrationTest {

    static final String SHA = "1".repeat(40);
    static final String PARENT = "2".repeat(40);

    static final String INSTALLATION_CREATED = """
        {"action":"created","installation":{"id":77,"account":{"login":"demo-org"}},
         "repositories":[{"id":500,"full_name":"demo-org/bank","private":true}]}""";

    static final String PUSH = """
        {"ref":"refs/heads/main","before":"%s","after":"%s","deleted":false,
         "installation":{"id":77},
         "repository":{"id":500,"full_name":"demo-org/bank","default_branch":"main"},
         "head_commit":{"id":"%s","message":"Fix interest rounding",
                        "timestamp":"2026-12-01T10:15:00+05:30","author":{"username":"dev1"}}}"""
        .formatted(PARENT, SHA, SHA);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private final WebhookSignatureVerifier signer = new WebhookSignatureVerifier("test-secret");

    @BeforeEach
    void clean() {
        jdbc.update("TRUNCATE installations, repositories, commits, webhook_deliveries RESTART IDENTITY CASCADE");
    }

    private ResultActions send(String event, String delivery, String body, String signature)
            throws Exception {
        var request = post("/api/v1/github/webhook").contentType(MediaType.APPLICATION_JSON)
            .content(body).header("X-GitHub-Event", event).header("X-GitHub-Delivery", delivery);
        if (signature != null) {
            request.header("X-Hub-Signature-256", signature);
        }
        return mvc.perform(request);
    }

    private ResultActions sendSigned(String event, String delivery, String body) throws Exception {
        return send(event, delivery, body,
                    "sha256=" + signer.sign(body.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void installationThenPushStoresTheRepositoryAndTheCommit() throws Exception {
        sendSigned("installation", "d-1", INSTALLATION_CREATED)
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("processed"));
        sendSigned("push", "d-2", PUSH)
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("processed"));

        assertThat(jdbc.queryForObject("SELECT full_name FROM repositories", String.class))
            .isEqualTo("demo-org/bank");
        var commit = jdbc.queryForMap("SELECT sha, parent_sha, branch, message, author_login FROM commits");
        assertThat(commit).containsEntry("sha", SHA).containsEntry("parent_sha", PARENT)
            .containsEntry("branch", "main").containsEntry("message", "Fix interest rounding")
            .containsEntry("author_login", "dev1");
    }

    @Test
    void unsignedOrWronglySignedRequestsAreRejectedAndChangeNothing() throws Exception {
        send("installation", "d-1", INSTALLATION_CREATED, null)
            .andExpect(status().isUnauthorized());
        send("installation", "d-2", INSTALLATION_CREATED,
             "sha256=" + new WebhookSignatureVerifier("guess").sign(
                 INSTALLATION_CREATED.getBytes(StandardCharsets.UTF_8)))
            .andExpect(status().isUnauthorized());
        // A real signature, but for a different body (someone changed the payload in transit).
        send("installation", "d-3", INSTALLATION_CREATED.replace("bank", "evil"),
             "sha256=" + signer.sign(INSTALLATION_CREATED.getBytes(StandardCharsets.UTF_8)))
            .andExpect(status().isUnauthorized());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM installations", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM webhook_deliveries", Integer.class)).isZero();
    }

    @Test
    void aRepeatedDeliveryIsHandledOnlyOnce() throws Exception {
        sendSigned("installation", "d-1", INSTALLATION_CREATED).andExpect(status().isOk());
        sendSigned("push", "d-2", PUSH).andExpect(jsonPath("$.status").value("processed"));
        jdbc.update("DELETE FROM commits");

        // GitHub retries with the same delivery id: skipped, so the commit is not re-created.
        sendSigned("push", "d-2", PUSH)
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("duplicate"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM commits", Integer.class)).isZero();
    }

    @Test
    void pushesFromRepositoriesThatAreNotInstalledAreIgnored() throws Exception {
        sendSigned("push", "d-1", PUSH)
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ignored"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM commits", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT detail FROM webhook_deliveries", String.class))
            .isEqualTo("repository not installed");
    }

    @Test
    void suspendedInstallationsAreIgnoredAndUninstallingDeletesTheirData() throws Exception {
        sendSigned("installation", "d-1", INSTALLATION_CREATED).andExpect(status().isOk());
        sendSigned("installation", "d-2", """
            {"action":"suspend","installation":{"id":77,"account":{"login":"demo-org"}}}""");
        sendSigned("push", "d-3", PUSH).andExpect(jsonPath("$.status").value("ignored"));

        sendSigned("installation", "d-4", """
            {"action":"deleted","installation":{"id":77,"account":{"login":"demo-org"}}}""")
            .andExpect(jsonPath("$.status").value("processed"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM repositories", Integer.class)).isZero();
    }

    @Test
    void oversizedAndMalformedBodiesAreRejected() throws Exception {
        String big = "{\"x\":\"" + "a".repeat(5000) + "\"}";
        sendSigned("push", "d-1", big).andExpect(status().isPayloadTooLarge());
        sendSigned("push", "d-2", "{not json").andExpect(status().isBadRequest());
    }

    @Test
    void deletedBranchPushesAreIgnored() throws Exception {
        sendSigned("installation", "d-1", INSTALLATION_CREATED);
        sendSigned("push", "d-2", PUSH.replace("\"after\":\"" + SHA, "\"after\":\"" + "0".repeat(40))
                                       .replace("\"deleted\":false", "\"deleted\":true"))
            .andExpect(jsonPath("$.status").value("ignored"));
    }
}
