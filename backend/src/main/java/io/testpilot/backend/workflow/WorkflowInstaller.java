package io.testpilot.backend.workflow;

import io.testpilot.backend.github.GitHubClient;
import io.testpilot.backend.github.GitHubClient.GitHubApiException;
import io.testpilot.backend.github.GitHubClient.RemoteFile;
import io.testpilot.backend.github.GitHubClient.Repo;
import io.testpilot.backend.project.Project;
import io.testpilot.backend.project.ProjectRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Writes the TestPilot workflow into a repository with the user's GitHub token: either one commit on
 * the default branch, or a branch and a pull request (for protected branches, or to review first).
 */
@Service
public class WorkflowInstaller {

    public enum Mode { COMMIT, PULL_REQUEST }

    /** Why an installation failed, as a short code the dashboard turns into a message. */
    public static class InstallException extends RuntimeException {
        private final String code;

        public InstallException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    public record Result(String status, String url) {
    }

    static final String BRANCH = "testpilot/install-workflow";
    private static final Logger log = LoggerFactory.getLogger(WorkflowInstaller.class);

    private final GitHubClient github;
    private final WorkflowFile workflow;
    private final ProjectRepository projects;

    public WorkflowInstaller(GitHubClient github, WorkflowFile workflow, ProjectRepository projects) {
        this.github = github;
        this.workflow = workflow;
        this.projects = projects;
    }

    public Result install(Project project, Mode mode, String token) {
        if (workflow.problem() != null) {
            throw new InstallException("not-configured", workflow.problem());
        }
        String owner = project.repoOwner();
        String name = project.repoName();
        try {
            Repo repo = github.repository(owner, name, token);
            if (!repo.canPush()) {
                throw new InstallException("no-access", "Your GitHub account can't write to " + project.fullName() + ".");
            }
            String base = repo.defaultBranch();
            String content = workflow.content();
            Result result = mode == Mode.COMMIT
                    ? commit(owner, name, base, content, repo.htmlUrl(), token)
                    : pullRequest(owner, name, base, content, token);
            projects.setWorkflow(project.id(), result.status(), result.url());
            return result;
        } catch (GitHubApiException e) {
            log.info("Installing the workflow in {} failed: GitHub HTTP {}", project.fullName(), e.status());
            throw switch (e.status()) {
                case 401 -> new InstallException("github-auth", "GitHub did not accept the authorization.");
                case 403, 404 -> new InstallException("no-access", "GitHub refused access to " + project.fullName()
                        + " (private repositories need the \"repo\" scope).");
                case 409, 422 -> mode == Mode.COMMIT
                        ? new InstallException("protected", "The default branch is protected.")
                        : new InstallException("failed", "GitHub refused the change (HTTP " + e.status() + ").");
                default -> new InstallException("failed", "GitHub answered HTTP " + e.status() + ".");
            };
        }
    }

    private Result commit(String owner, String name, String branch, String content, String htmlUrl, String token) {
        Optional<RemoteFile> existing = github.file(owner, name, WorkflowFile.PATH, branch, token);
        String fileUrl = htmlUrl + "/blob/" + branch + "/" + WorkflowFile.PATH;
        if (existing.isPresent() && existing.get().content().equals(content)) {
            return new Result("COMMITTED", fileUrl);   // already up to date
        }
        String url = github.putFile(owner, name, WorkflowFile.PATH, branch,
                existing.isPresent() ? "Update TestPilot workflow" : "Add TestPilot workflow", content,
                existing.map(RemoteFile::sha).orElse(null), token);
        return new Result("COMMITTED", url.isBlank() ? fileUrl : url);
    }

    private Result pullRequest(String owner, String name, String base, String content, String token) {
        github.createBranch(owner, name, BRANCH, github.branchHead(owner, name, base, token), token);
        Optional<RemoteFile> existing = github.file(owner, name, WorkflowFile.PATH, BRANCH, token);
        if (existing.isEmpty() || !existing.get().content().equals(content)) {
            github.putFile(owner, name, WorkflowFile.PATH, BRANCH,
                    existing.isPresent() ? "Update TestPilot workflow" : "Add TestPilot workflow", content,
                    existing.map(RemoteFile::sha).orElse(null), token);
        }
        String url = github.pullRequest(owner, name, BRANCH, base, "Add TestPilot workflow", """
                This adds `.github/workflows/testpilot.yml`. On every push it sends the code update to TestPilot \
                before the tests run, and runs only the test classes TestPilot selects (every test if TestPilot \
                can't be reached). No secret is needed: the job proves which repository it runs for with a \
                GitHub OIDC token.

                If this repository already has a workflow that runs all tests on every push, you can remove it \
                after merging, or keep it (for example on a schedule) as a safety net.""", token);
        return new Result("PULL_REQUEST", url);
    }
}
