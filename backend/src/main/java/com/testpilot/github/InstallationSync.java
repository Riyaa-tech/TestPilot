package com.testpilot.github;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Asks GitHub where the App is installed, as a safety net for lost webhooks.
 *
 * <p>Why: during a trial the server's public address can change (a free tunnel gets a new
 * address on every restart). Webhooks sent to the old address are lost. Example: you install
 * the App on {@code you/commons-text-trial} while the address is stale. Without this sync,
 * TestPilot would never learn about the repository, and every run would record nothing.
 *
 * <p>It only adds and updates. Removing data is left to GitHub's explicit "uninstalled" and
 * "repository removed" events, so a partial answer from GitHub can never delete trial data.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "testpilot.github.installation-sync-enabled", havingValue = "true",
                       matchIfMissing = true)
public class InstallationSync {

    private static final Logger log = LoggerFactory.getLogger(InstallationSync.class);

    private final GitHubAppClient github;
    private final RepositoryRegistry registry;

    public InstallationSync(GitHubAppClient github, RepositoryRegistry registry) {
        this.github = github;
        this.registry = registry;
    }

    @Scheduled(initialDelayString = "${testpilot.github.installation-sync-initial-delay:20s}",
               fixedDelayString = "${testpilot.github.installation-sync-interval:10m}")
    public void scheduled() {
        try {
            int repositories = syncAll();
            if (repositories >= 0) {
                log.info("Installation sync: {} repositories known to GitHub", repositories);
            }
        } catch (RuntimeException e) {
            log.warn("Installation sync failed, will retry: {}", e.getClass().getSimpleName());
        }
    }

    /** Returns how many repositories GitHub listed, or -1 if the App isn't configured. */
    public int syncAll() {
        if (!github.isEnabled()) {
            return -1;
        }
        int count = 0;
        for (GitHubAppClient.Installation installation : github.installations()) {
            long id = registry.installation(installation.id(), installation.accountLogin());
            registry.setSuspended(installation.id(), installation.suspended());
            if (installation.suspended()) {
                continue;
            }
            for (GitHubAppClient.InstalledRepository repo : github.installationRepositories(installation.id())) {
                registry.repository(id, repo.id(), repo.fullName(), repo.defaultBranch());
                count++;
            }
        }
        return count;
    }
}
