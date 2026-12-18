package com.testpilot.auth;

import com.testpilot.github.GitHubProperties;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * At login, copies "which TestPilot repositories may this person see?" from GitHub.
 *
 * <p>GitHub answers with the person's own token, so the answer is exactly their GitHub access.
 * Example: Asha can read {@code demo-org/bank} but not {@code demo-org/payroll}; both have
 * TestPilot installed. After login she sees only {@code bank} in the dashboard.
 */
@Component
public class RepositoryAccessSync {

    /** Upper bound on pages read per list (100 items each), against runaway loops. */
    static final int MAX_PAGES = 20;

    /** The person, as GitHub describes them. */
    public record GitHubUser(long githubId, String login, String avatarUrl) {
    }

    private final RestClient http;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public RepositoryAccessSync(GitHubProperties github, JdbcClient jdbc, TransactionTemplate tx) {
        this.http = RestClient.builder().baseUrl(github.apiUrl())
            .defaultHeader("Accept", "application/vnd.github+json")
            .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
            .defaultHeader("User-Agent", "TestPilot").build();
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** Stores the person and replaces their repository access. Returns our user id. */
    public long sync(GitHubUser user, String userToken) {
        Map<Long, String> roles = new LinkedHashMap<>(); // GitHub repository id → VIEWER/ADMIN
        List<Long> ours = jdbc.sql("""
                SELECT github_installation_id FROM installations WHERE suspended_at IS NULL""")
            .query(Long.class).list();
        for (JsonNode installation : pages("/user/installations", "installations", userToken)) {
            long id = installation.path("id").asLong();
            if (!ours.contains(id)) {
                continue; // An installation of some other GitHub App.
            }
            for (JsonNode repo : pages("/user/installations/" + id + "/repositories", "repositories",
                                       userToken)) {
                boolean admin = repo.path("permissions").path("admin").asBoolean(false);
                roles.merge(repo.path("id").asLong(), admin ? "ADMIN" : "VIEWER",
                            (a, b) -> "ADMIN".equals(a) ? a : b);
            }
        }
        return tx.execute(status -> {
            long userId = jdbc.sql("""
                    INSERT INTO users (github_id, login, avatar_url, last_login_at)
                    VALUES (:g, :login, :avatar, now())
                    ON CONFLICT (github_id) DO UPDATE SET login = EXCLUDED.login,
                        avatar_url = EXCLUDED.avatar_url, last_login_at = now()
                    RETURNING id""")
                .param("g", user.githubId()).param("login", user.login())
                .param("avatar", user.avatarUrl()).query(Long.class).single();
            jdbc.sql("DELETE FROM user_repo_access WHERE user_id = :u").param("u", userId).update();
            roles.forEach((githubRepoId, role) -> jdbc.sql("""
                    INSERT INTO user_repo_access (user_id, repository_id, role)
                    SELECT :u, id, :role FROM repositories WHERE github_repo_id = :g""")
                .param("u", userId).param("role", role).param("g", githubRepoId).update());
            return userId;
        });
    }

    private List<JsonNode> pages(String path, String field, String token) {
        List<JsonNode> all = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode body = http.get().uri(path + "?per_page=100&page=" + page)
                .header("Authorization", "Bearer " + token).retrieve().body(JsonNode.class);
            JsonNode items = body == null ? null : body.path(field);
            if (items == null || !items.isArray() || items.isEmpty()) {
                break;
            }
            items.forEach(all::add);
            if (items.size() < 100) {
                break;
            }
        }
        return all;
    }
}
