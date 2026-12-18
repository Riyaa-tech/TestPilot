package com.testpilot.results;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code POST /api/v1/runs/{selectionId}/results}: the Action's test results for a selection.
 *
 * <p>Body: a JSON summary (see {@link ResultsUpload}), at most {@link #MAX_BYTES}. Answers:
 * 201 stored, 200 duplicate (already stored), 400 invalid, 404 not this run's selection,
 * 413 too large.
 */
@RestController
@RequestMapping("/api/v1/runs")
public class ResultsController {

    /** 20,000 classes at ~120 bytes each fit easily. */
    static final int MAX_BYTES = 5 * 1024 * 1024;

    /** Published after results are stored, for the GitHub Check Run summary. */
    public record ResultsStored(long selectionId, long testRunId) {
    }

    private final ResultsService service;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;

    public ResultsController(ResultsService service, ObjectMapper json,
                             ApplicationEventPublisher events) {
        this.service = service;
        // Unknown fields are an error: a typo in a field name should fail loudly, not be lost.
        this.json = json.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        this.events = events;
    }

    @PostMapping("/{selectionId}/results")
    public ResponseEntity<Map<String, Object>> upload(@PathVariable long selectionId,
                                                      @AuthenticationPrincipal Jwt token,
                                                      HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MAX_BYTES) {
            return reply(HttpStatus.PAYLOAD_TOO_LARGE, "too large", List.of());
        }
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes(MAX_BYTES + 1);
        }
        if (body.length > MAX_BYTES) {
            return reply(HttpStatus.PAYLOAD_TOO_LARGE, "too large", List.of());
        }
        ResultsUpload upload;
        try {
            upload = json.readValue(body, ResultsUpload.class);
        } catch (JacksonException e) {
            return reply(HttpStatus.BAD_REQUEST, "invalid JSON", List.of());
        }
        List<String> problems = upload == null ? List.of("empty body") : upload.problems();
        if (!problems.isEmpty()) {
            return reply(HttpStatus.BAD_REQUEST, "invalid", problems);
        }
        ResultsService.Stored stored = service.store(token, selectionId, upload);
        return switch (stored.status()) {
            case NOT_FOUND -> reply(HttpStatus.NOT_FOUND, "not found", List.of());
            case DUPLICATE -> reply(HttpStatus.OK, "duplicate", List.of());
            case STORED -> {
                events.publishEvent(new ResultsStored(selectionId, stored.testRunId()));
                yield reply(HttpStatus.CREATED, "stored", List.of());
            }
        };
    }

    private static ResponseEntity<Map<String, Object>> reply(HttpStatus status, String text,
                                                             List<String> problems) {
        return ResponseEntity.status(status).body(problems.isEmpty()
                ? Map.of("status", text) : Map.of("status", text, "problems", problems));
    }
}
