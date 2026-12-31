package io.testpilot.backend.update;

import io.testpilot.backend.config.ApiError;
import io.testpilot.backend.project.ProjectRepository;
import io.testpilot.backend.user.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/** Code update history of a project: commits, changed files, blame, test selections and results. */
@RestController
public class HistoryController {

    private final ProjectRepository projects;
    private final UpdateRepository updates;
    private final MlScorer ml;

    public HistoryController(ProjectRepository projects, UpdateRepository updates, MlScorer ml) {
        this.projects = projects;
        this.updates = updates;
        this.ml = ml;
    }

    @GetMapping("/api/projects/{id}/updates")
    public List<Map<String, Object>> history(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                             @RequestParam(defaultValue = "50") int limit) {
        projects.findForOwner(id, user.id()).orElseThrow(() -> ApiError.notFound("Project"));
        return updates.history(id, Math.max(1, Math.min(limit, 200)));
    }

    /** Is the ML model up, and which one. */
    @GetMapping("/api/status")
    public Map<String, Object> status() {
        JsonNode health = ml.health();
        return Map.of("mlService", health == null ? "DOWN" : "UP",
                "modelVersion", health == null ? "" : health.path("modelVersion").asString(""));
    }
}
