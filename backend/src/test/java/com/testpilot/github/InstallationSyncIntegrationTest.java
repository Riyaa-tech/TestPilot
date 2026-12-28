package com.testpilot.github;

import static org.assertj.core.api.Assertions.assertThat;

import com.testpilot.TestcontainersConfig;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The safety net for lost installation webhooks. */
@SpringBootTest(properties = {"testpilot.jobs.scheduler-enabled=false",
                              "testpilot.github.installation-sync-initial-delay=1h"})
@Import({TestcontainersConfig.class, TestTokens.class})
class InstallationSyncIntegrationTest {

    static final FakeGitHub GITHUB = start();

    @DynamicPropertySource
    static void github(DynamicPropertyRegistry registry) throws IOException {
        registry.add("testpilot.github.api-url", GITHUB::url);
        registry.add("testpilot.github.app-client-id", () -> "Iv1.testclient");
        String keyPath = FakeGitHub.writePkcs8Pem(TestTokens.GITHUB_KEY).toString();
        registry.add("testpilot.github.private-key-path", () -> keyPath);
    }

    @Autowired
    private InstallationSync sync;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterAll
    static void stop() {
        GITHUB.close();
    }

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE installations RESTART IDENTITY CASCADE");
        GITHUB.requests().clear();
        GITHUB.appInstallations = """
            [{"id":77,"account":{"login":"asha"},"suspended_at":null},
             {"id":88,"account":{"login":"paused-org"},"suspended_at":"2026-12-01T00:00:00Z"}]""";
        GITHUB.installationRepositories.put(77L, """
            [{"id":500,"full_name":"asha/commons-text-trial","default_branch":"master"}]""");
        GITHUB.installationRepositories.put(88L, "[{\"id\":900,\"full_name\":\"paused-org/x\"}]");
    }

    @Test
    void learnsInstallationsAndRepositoriesWhoseWebhooksWereLost() {
        assertThat(sync.syncAll()).isEqualTo(1);

        assertThat(jdbc.queryForList("SELECT full_name || '@' || default_branch FROM repositories", String.class))
            .containsExactly("asha/commons-text-trial@master");
        assertThat(jdbc.queryForList("""
                SELECT account_login || ':' || (suspended_at IS NOT NULL) FROM installations ORDER BY 1""",
                String.class))
            .containsExactly("asha:false", "paused-org:true");
        // Listing repositories uses the smallest permission, for the whole installation.
        assertThat(GITHUB.requests().stream().filter(r -> r.path().equals("/app/installations/77/access_tokens")))
            .singleElement().satisfies(r -> assertThat(r.body()).contains("\"metadata\":\"read\"")
                .doesNotContain("repository_ids"));
    }

    @Test
    void neverDeletesWhatGitHubDidNotList() {
        sync.syncAll();
        long repo = jdbc.queryForObject("SELECT id FROM repositories", Long.class);
        jdbc.update("INSERT INTO commits (repository_id, sha) VALUES (?, ?)", repo, "a".repeat(40));
        GITHUB.installationRepositories.put(77L, "[]"); // e.g. a partial answer

        sync.syncAll();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM commits", Long.class)).isEqualTo(1);
    }

    @Test
    void anUnreachableGitHubChangesNothing() {
        GITHUB.appInstallations = null; // 404

        sync.scheduled(); // logs and carries on

        assertThat(jdbc.queryForObject("SELECT count(*) FROM installations", Long.class)).isZero();
    }

    private static FakeGitHub start() {
        try {
            return new FakeGitHub();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
