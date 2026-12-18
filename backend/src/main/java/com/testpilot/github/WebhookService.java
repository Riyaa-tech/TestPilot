package com.testpilot.github;

import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Turns verified GitHub webhook events into database rows.
 *
 * <p>Only metadata is stored (ids, names, commit SHAs and messages). Source code, diffs and
 * tokens never pass through here.
 *
 * <p>Example: a developer pushes commit {@code abc123} to {@code main}. GitHub sends a
 * {@code push} event; this service stores one {@code commits} row (repo, sha, branch, parent).
 * When the repository's workflow later asks "which tests for abc123?", the commit is known.
 */
@Service
public class WebhookService {

    private static final String ZERO_SHA = "0".repeat(40);

    /** What happened to a delivery; stored in {@code webhook_deliveries}. */
    public record Outcome(String status, String detail, Long repositoryId) {
        static Outcome processed(String detail, Long repositoryId) {
            return new Outcome("PROCESSED", detail, repositoryId);
        }

        static Outcome ignored(String detail) {
            return new Outcome("IGNORED", detail, null);
        }
    }

    private final JdbcClient jdbc;

    public WebhookService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Records a delivery id. Returns false if GitHub already sent it and we handled it (GitHub
     * retries deliveries, and an admin can press "Redeliver"), so the caller skips the duplicate.
     * A delivery that FAILED on our side may be tried again.
     */
    public boolean recordDelivery(String deliveryId, String event) {
        int inserted = jdbc.sql("""
                INSERT INTO webhook_deliveries (delivery_id, event, status)
                VALUES (:id, :event, 'RECEIVED')
                ON CONFLICT (delivery_id) DO UPDATE SET status = 'RECEIVED', received_at = now()
                WHERE webhook_deliveries.status = 'FAILED'""")
            .param("id", deliveryId).param("event", event).update();
        return inserted == 1;
    }

    public void finishDelivery(String deliveryId, Outcome outcome) {
        jdbc.sql("""
                UPDATE webhook_deliveries SET status = :status, detail = :detail,
                       repository_id = :repo WHERE delivery_id = :id""")
            .param("status", outcome.status()).param("detail", truncate(outcome.detail()))
            .param("repo", outcome.repositoryId()).param("id", deliveryId).update();
    }

    @Transactional
    public Outcome handle(String event, JsonNode payload) {
        return switch (event) {
            case "ping" -> Outcome.ignored("ping");
            case "installation" -> installation(payload);
            case "installation_repositories" -> installationRepositories(payload);
            case "push" -> push(payload);
            case "pull_request" -> pullRequest(payload);
            default -> Outcome.ignored("event not used: " + event);
        };
    }

    // ------------------------------------------------------------------ installation events

    private Outcome installation(JsonNode p) {
        String action = p.path("action").asString("");
        JsonNode inst = p.path("installation");
        long githubId = inst.path("id").asLong();
        switch (action) {
            case "created" -> {
                long id = upsertInstallation(githubId, inst.path("account").path("login").asString(""));
                for (JsonNode repo : p.path("repositories")) {
                    upsertRepository(id, repo, null);
                }
                return Outcome.processed("installation created", null);
            }
            case "deleted" -> {
                // Cascades to repositories, commits and later tables: uninstalling removes data.
                jdbc.sql("DELETE FROM installations WHERE github_installation_id = :g")
                    .param("g", githubId).update();
                return Outcome.processed("installation deleted", null);
            }
            case "suspend", "unsuspend" -> {
                jdbc.sql("""
                        UPDATE installations SET suspended_at = CASE WHEN :s THEN now() END
                        WHERE github_installation_id = :g""")
                    .param("s", action.equals("suspend")).param("g", githubId).update();
                return Outcome.processed("installation " + action, null);
            }
            default -> {
                return Outcome.ignored("installation action not used: " + action);
            }
        }
    }

    private Outcome installationRepositories(JsonNode p) {
        JsonNode inst = p.path("installation");
        long id = upsertInstallation(inst.path("id").asLong(),
                                     inst.path("account").path("login").asString(""));
        for (JsonNode repo : p.path("repositories_added")) {
            upsertRepository(id, repo, null);
        }
        for (JsonNode repo : p.path("repositories_removed")) {
            jdbc.sql("DELETE FROM repositories WHERE github_repo_id = :r")
                .param("r", repo.path("id").asLong()).update();
        }
        return Outcome.processed("repositories " + p.path("action").asString(""), null);
    }

    // ------------------------------------------------------------------ code events

    private Outcome push(JsonNode p) {
        String after = p.path("after").asString("");
        if (p.path("deleted").asBoolean(false) || after.equals(ZERO_SHA) || !isSha(after)) {
            return Outcome.ignored("branch deleted or no head commit");
        }
        Optional<Long> repoId = knownRepository(p);
        if (repoId.isEmpty()) {
            return Outcome.ignored("repository not installed");
        }
        String before = p.path("before").asString("");
        JsonNode head = p.path("head_commit");
        upsertCommit(repoId.get(), after, isSha(before) && !before.equals(ZERO_SHA) ? before : null,
                     branchOf(p.path("ref").asString("")), null,
                     head.path("message").asString(null),
                     head.path("author").path("username").asString(null),
                     parseTime(head.path("timestamp").asString(null)));
        return Outcome.processed("push " + after.substring(0, 7), repoId.get());
    }

    private Outcome pullRequest(JsonNode p) {
        String action = p.path("action").asString("");
        if (!(action.equals("opened") || action.equals("synchronize") || action.equals("reopened"))) {
            return Outcome.ignored("pull_request action not used: " + action);
        }
        Optional<Long> repoId = knownRepository(p);
        if (repoId.isEmpty()) {
            return Outcome.ignored("repository not installed");
        }
        JsonNode pr = p.path("pull_request");
        String sha = pr.path("head").path("sha").asString("");
        if (!isSha(sha)) {
            return Outcome.ignored("no head sha");
        }
        upsertCommit(repoId.get(), sha, null, pr.path("head").path("ref").asString(null),
                     p.path("number").asInt(), null, pr.path("user").path("login").asString(null),
                     null);
        return Outcome.processed("pull_request #" + p.path("number").asInt(), repoId.get());
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The repository row for an event, adding it if its installation is known but the
     * repository row is missing (for example if an earlier event was lost).
     */
    private Optional<Long> knownRepository(JsonNode p) {
        Optional<Long> installation = jdbc.sql("""
                SELECT id FROM installations
                WHERE github_installation_id = :g AND suspended_at IS NULL""")
            .param("g", p.path("installation").path("id").asLong())
            .query(Long.class).optional();
        return installation.map(id -> upsertRepository(id, p.path("repository"),
                p.path("repository").path("default_branch").asString(null)));
    }

    private long upsertInstallation(long githubId, String login) {
        return jdbc.sql("""
                INSERT INTO installations (github_installation_id, account_login)
                VALUES (:g, :login)
                ON CONFLICT (github_installation_id) DO UPDATE SET account_login = EXCLUDED.account_login
                RETURNING id""")
            .param("g", githubId).param("login", login).query(Long.class).single();
    }

    private long upsertRepository(long installationId, JsonNode repo, String defaultBranch) {
        return jdbc.sql("""
                INSERT INTO repositories (installation_id, github_repo_id, full_name, default_branch)
                VALUES (:inst, :rid, :name, COALESCE(:branch, 'main'))
                ON CONFLICT (github_repo_id) DO UPDATE
                   SET full_name = EXCLUDED.full_name, installation_id = EXCLUDED.installation_id,
                       default_branch = COALESCE(:branch, repositories.default_branch)
                RETURNING id""")
            .param("inst", installationId).param("rid", repo.path("id").asLong())
            .param("name", repo.path("full_name").asString(""))
            .param("branch", defaultBranch).query(Long.class).single();
    }

    private void upsertCommit(long repoId, String sha, String parent, String branch, Integer pr,
                              String message, String author, OffsetDateTime at) {
        // The first sighting creates the row; later ones only fill in what was missing.
        jdbc.sql("""
                INSERT INTO commits (repository_id, sha, parent_sha, branch, pr_number, message,
                                     author_login, committed_at)
                VALUES (:repo, :sha, :parent, :branch, :pr, :msg, :author, :at)
                ON CONFLICT (repository_id, sha) DO UPDATE SET
                    parent_sha = COALESCE(commits.parent_sha, EXCLUDED.parent_sha),
                    branch = COALESCE(commits.branch, EXCLUDED.branch),
                    pr_number = COALESCE(EXCLUDED.pr_number, commits.pr_number),
                    message = COALESCE(commits.message, EXCLUDED.message),
                    author_login = COALESCE(commits.author_login, EXCLUDED.author_login),
                    committed_at = COALESCE(commits.committed_at, EXCLUDED.committed_at)""")
            .param("repo", repoId).param("sha", sha).param("parent", parent)
            .param("branch", branch).param("pr", pr).param("msg", message)
            .param("author", author).param("at", at).update();
    }

    static boolean isSha(String s) {
        return s != null && s.matches("[0-9a-f]{40}");
    }

    private static String branchOf(String ref) {
        return ref.startsWith("refs/heads/") ? ref.substring("refs/heads/".length()) : null;
    }

    private static OffsetDateTime parseTime(String s) {
        try {
            return s == null ? null : OffsetDateTime.parse(s);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 255 ? s : s.substring(0, 255);
    }
}
