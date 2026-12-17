package com.testpilot.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.testpilot.TestcontainersConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Checks the database rules that later milestones rely on (uniqueness, value ranges). */
@SpringBootTest
@Import(TestcontainersConfig.class)
class FoundationSchemaIntegrationTest {

    private static final String SHA = "a".repeat(40);

    @Autowired
    private JdbcTemplate jdbc;

    private long repoId;

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE installations, repositories, commits, webhook_deliveries RESTART IDENTITY CASCADE");
        long installationId = jdbc.queryForObject(
            "INSERT INTO installations (github_installation_id, account_login) VALUES (1, 'demo') RETURNING id",
            Long.class);
        repoId = jdbc.queryForObject(
            "INSERT INTO repositories (installation_id, github_repo_id, full_name) VALUES (?, 100, 'demo/bank') RETURNING id",
            Long.class, installationId);
    }

    @Test
    void sameCommitCannotBeStoredTwiceForARepository() {
        jdbc.update("INSERT INTO commits (repository_id, sha) VALUES (?, ?)", repoId, SHA);

        assertThatThrownBy(() -> jdbc.update("INSERT INTO commits (repository_id, sha) VALUES (?, ?)", repoId, SHA))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void duplicateWebhookDeliveryIsRejected() {
        jdbc.update("INSERT INTO webhook_deliveries (delivery_id, event, status) VALUES ('d-1', 'push', 'RECEIVED')");

        assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO webhook_deliveries (delivery_id, event, status) VALUES ('d-1', 'push', 'RECEIVED')"))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void riskTargetDefaultsToOnePercentAndMustBeBetweenZeroAndOne() {
        Double alpha = jdbc.queryForObject("SELECT risk_target_alpha FROM repositories WHERE id = ?", Double.class, repoId);
        assertThat(alpha).isEqualTo(0.01);

        assertThatThrownBy(() -> jdbc.update("UPDATE repositories SET risk_target_alpha = 1.5 WHERE id = ?", repoId))
            .isInstanceOf(DataIntegrityViolationException.class);
    }
}
