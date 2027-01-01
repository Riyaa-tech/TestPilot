package io.testpilot.backend;

import io.testpilot.backend.config.TestPilotProperties;
import io.testpilot.backend.workflow.WorkflowFile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowFileTest {

    static TestPilotProperties props(String publicUrl, String action) {
        return new TestPilotProperties("http://localhost:8081", publicUrl, 1,
                new TestPilotProperties.GitHub("https://github.com", "https://api.github.com", "", "", List.of(), List.of()),
                new TestPilotProperties.Workflow(action, "21"),
                new TestPilotProperties.Oidc("https://token.actions.githubusercontent.com", "https://x/jwks"),
                new TestPilotProperties.Ml("http://ml", 1), new TestPilotProperties.Selection(0.5, 0.05));
    }

    @Test
    void workflowCallsThisServerWithOidcAndNoSecret() {
        WorkflowFile file = new WorkflowFile(props("https://testpilot.example.com/", "riyaa-tech/testpilot/action@main"));
        assertThat(file.problem()).isNull();
        String yml = file.content();
        assertThat(yml).contains("id-token: write")
                .contains("fetch-depth: 0")
                .contains("uses: riyaa-tech/testpilot/action@main")
                .contains("server-url: \"https://testpilot.example.com\"")
                .contains("java-version: \"21\"")
                .doesNotContain("secrets.");
        assertThat(yml.lines()).noneMatch(line -> line.trim().startsWith("token:"));
    }

    @Test
    void refusesAddressesGitHubCannotReachAndOddSettings() {
        assertThat(new WorkflowFile(props("", "riyaa-tech/testpilot/action@main")).problem())
                .contains("http://localhost:8081").contains("https://");
        assertThat(new WorkflowFile(props("https://tp.example.com\"\n  evil: x", "a/b@main")).problem()).isNotNull();
        assertThat(new WorkflowFile(props("https://tp.example.com", "a/b@main\n  run: x")).problem()).isNotNull();
    }
}
