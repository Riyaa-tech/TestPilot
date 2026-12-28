package com.testpilot.system;

import com.testpilot.auth.GitHubLogin;
import com.testpilot.github.GitHubAppClient;
import com.testpilot.github.GitHubProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.springframework.boot.info.BuildProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public status endpoint used by the dashboard to show that every part of the stack is wired up:
 * backend version, database schema version, and ML service health.
 */
@RestController
@RequestMapping("/api/v1/system")
public class SystemController {

    private final Flyway flyway;
    private final MlServiceClient mlServiceClient;
    private final ObjectProvider<BuildProperties> buildProperties;
    private final GitHubAppClient github;
    private final GitHubProperties githubProperties;
    private final GitHubLogin login;

    public SystemController(Flyway flyway, MlServiceClient mlServiceClient,
                            ObjectProvider<BuildProperties> buildProperties, GitHubAppClient github,
                            GitHubProperties githubProperties, GitHubLogin login) {
        this.flyway = flyway;
        this.mlServiceClient = mlServiceClient;
        this.buildProperties = buildProperties;
        this.github = github;
        this.githubProperties = githubProperties;
        this.login = login;
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        var current = flyway.info().current();
        BuildProperties build = buildProperties.getIfAvailable();

        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", "TestPilot");
        info.put("version", build != null ? build.getVersion() : "dev");
        info.put("schemaVersion", current != null ? current.getVersion().getVersion() : null);
        info.put("mlService", mlServiceClient.health());
        // Setup check: only yes/no, never a secret or how many repositories there are.
        info.put("github", Map.of(
            "appConfigured", github.isEnabled(),
            "webhookSecretConfigured", !githubProperties.webhookSecret().isBlank(),
            "loginConfigured", login.isEnabled()));
        return info;
    }
}
