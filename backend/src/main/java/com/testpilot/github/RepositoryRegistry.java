package com.testpilot.github;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Stores installations and repositories, from webhooks or from {@link InstallationSync}.
 * Only adds and updates: removing data is left to GitHub's explicit "uninstalled" events.
 */
@Component
public class RepositoryRegistry {

    private final JdbcClient jdbc;

    public RepositoryRegistry(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns our id for the installation. */
    public long installation(long githubInstallationId, String accountLogin) {
        return jdbc.sql("""
                INSERT INTO installations (github_installation_id, account_login)
                VALUES (:g, :login)
                ON CONFLICT (github_installation_id) DO UPDATE SET account_login = EXCLUDED.account_login
                RETURNING id""")
            .param("g", githubInstallationId).param("login", accountLogin).query(Long.class).single();
    }

    /** Returns our id for the repository. {@code defaultBranch} may be null (unknown). */
    public long repository(long installationId, long githubRepoId, String fullName, String defaultBranch) {
        return jdbc.sql("""
                INSERT INTO repositories (installation_id, github_repo_id, full_name, default_branch)
                VALUES (:inst, :rid, :name, COALESCE(:branch, 'main'))
                ON CONFLICT (github_repo_id) DO UPDATE
                   SET full_name = EXCLUDED.full_name, installation_id = EXCLUDED.installation_id,
                       default_branch = COALESCE(:branch, repositories.default_branch)
                RETURNING id""")
            .param("inst", installationId).param("rid", githubRepoId).param("name", fullName)
            .param("branch", defaultBranch).query(Long.class).single();
    }

    public void setSuspended(long githubInstallationId, boolean suspended) {
        jdbc.sql("""
                UPDATE installations SET suspended_at = CASE WHEN :s THEN COALESCE(suspended_at, now()) END
                WHERE github_installation_id = :g""")
            .param("s", suspended).param("g", githubInstallationId).update();
    }
}
