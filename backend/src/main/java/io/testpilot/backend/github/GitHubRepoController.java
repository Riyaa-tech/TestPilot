package io.testpilot.backend.github;

import io.testpilot.backend.user.SessionLogin;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The signed-in user's GitHub repositories, to pick one when adding a project. */
@RestController
public class GitHubRepoController {

    private final GitHubClient github;
    private final SessionLogin sessionLogin;

    public GitHubRepoController(GitHubClient github, SessionLogin sessionLogin) {
        this.github = github;
        this.sessionLogin = sessionLogin;
    }

    @GetMapping("/api/github/repos")
    public List<Map<String, Object>> repos(HttpServletRequest req) {
        String token = sessionLogin.githubToken(req);
        if (token == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in with GitHub again.");
        }
        try {
            return github.repositories(token).stream().map(r -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("fullName", r.fullName());
                m.put("defaultBranch", r.defaultBranch());
                m.put("private", r.isPrivate());
                m.put("canPush", r.canPush());
                m.put("htmlUrl", r.htmlUrl());
                return m;
            }).toList();
        } catch (GitHubClient.GitHubApiException e) {
            throw new ResponseStatusException(e.status() == 401 ? HttpStatus.UNAUTHORIZED : HttpStatus.BAD_GATEWAY,
                    e.status() == 401 ? "Sign in with GitHub again." : "GitHub could not list your repositories.");
        }
    }
}
