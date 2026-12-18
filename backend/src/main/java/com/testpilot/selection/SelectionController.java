package com.testpilot.selection;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/v1/selections}: called by the TestPilot Action at the start of a workflow run,
 * with the run's OIDC token as {@code Authorization: Bearer ...}. No request body is needed.
 *
 * <p>Any answer other than 200 (or no answer in time) makes the Action run the full suite.
 */
@RestController
@RequestMapping("/api/v1/selections")
public class SelectionController {

    private final SelectionService service;

    public SelectionController(SelectionService service) {
        this.service = service;
    }

    @PostMapping
    public Map<String, Object> select(@AuthenticationPrincipal Jwt token) {
        SelectionService.Selection s = service.select(token);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("selectionId", s.id());
        body.put("decision", s.decision());
        body.put("reason", s.reason());
        body.put("message", s.message());
        body.put("tests", s.tests());
        body.put("policyVersion", s.policyVersion());
        return body;
    }

    @ExceptionHandler(SelectionService.NotInstalledException.class)
    ResponseEntity<Map<String, String>> notInstalled() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("status", "not_installed",
                "message", "The TestPilot GitHub App is not installed on this repository."));
    }
}
