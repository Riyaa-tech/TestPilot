package com.testpilot.dashboard;

import com.testpilot.auth.LoginSuccessHandler;
import com.testpilot.dashboard.DashboardViews.RepositoryItem;
import com.testpilot.dashboard.DashboardViews.RepositoryPage;
import com.testpilot.dashboard.DashboardViews.RunDetail;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only dashboard API for people signed in with GitHub. */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final DashboardService dashboard;

    public DashboardController(DashboardService dashboard) {
        this.dashboard = dashboard;
    }

    @GetMapping("/repositories")
    public List<RepositoryItem> repositories(@AuthenticationPrincipal OAuth2User user) {
        return dashboard.repositories(LoginSuccessHandler.githubId(user));
    }

    /** One repository: shadow summary and runs, newest first ({@code before} = next page). */
    @GetMapping("/repositories/{id}")
    public ResponseEntity<RepositoryPage> repository(@AuthenticationPrincipal OAuth2User user,
                                                     @PathVariable long id,
                                                     @RequestParam(required = false) Long before) {
        return ResponseEntity.of(dashboard.repository(LoginSuccessHandler.githubId(user), id, before));
    }

    @GetMapping("/runs/{id}")
    public ResponseEntity<RunDetail> run(@AuthenticationPrincipal OAuth2User user, @PathVariable long id) {
        return ResponseEntity.of(dashboard.run(LoginSuccessHandler.githubId(user), id));
    }
}
