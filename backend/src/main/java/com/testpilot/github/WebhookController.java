package com.testpilot.github;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Receives GitHub webhooks.
 *
 * <p>Order of checks, each one cheap before the next:
 * <ol>
 *   <li>read at most {@code maxWebhookBytes} of the body (a huge request can't fill memory);</li>
 *   <li>verify the HMAC signature on the raw bytes (401 if wrong, with no detail);</li>
 *   <li>record the delivery id; a repeat is answered 200 and skipped;</li>
 *   <li>only then parse the JSON and update the database.</li>
 * </ol>
 * The webhook is a <i>hint</i>: if one is lost, the Action's own request still works
 * (pull model, docs/01 section 2.2).
 */
@RestController
@RequestMapping("/api/v1/github")
public class WebhookController {

    private static final Logger log = LoggerFactory.getLogger(WebhookController.class);

    private final WebhookSignatureVerifier verifier;
    private final WebhookService service;
    private final ObjectMapper json;
    private final long maxBytes;

    public WebhookController(GitHubProperties props, WebhookService service, ObjectMapper json) {
        this.verifier = new WebhookSignatureVerifier(props.webhookSecret());
        this.service = service;
        this.json = json;
        this.maxBytes = props.maxWebhookBytes();
        if (!verifier.isConfigured()) {
            log.warn("No webhook secret configured: every webhook will be rejected");
        }
    }

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, String>> receive(
            HttpServletRequest request,
            @RequestHeader(value = "X-GitHub-Event", required = false) String event,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature)
            throws IOException {
        if (request.getContentLengthLong() > maxBytes) {
            return reply(HttpStatus.PAYLOAD_TOO_LARGE, "too large");
        }
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxBytes + 1));
        }
        if (body.length > maxBytes) {
            return reply(HttpStatus.PAYLOAD_TOO_LARGE, "too large");
        }
        if (!verifier.isValid(body, signature)) {
            // No hint about *why* it failed: that would help an attacker.
            return reply(HttpStatus.UNAUTHORIZED, "invalid signature");
        }
        if (event == null || deliveryId == null || deliveryId.isBlank() || deliveryId.length() > 64) {
            return reply(HttpStatus.BAD_REQUEST, "missing GitHub headers");
        }
        JsonNode payload;
        try {
            payload = json.readTree(body);
        } catch (JacksonException e) {
            return reply(HttpStatus.BAD_REQUEST, "invalid JSON");
        }
        if (!service.recordDelivery(deliveryId, event)) {
            return reply(HttpStatus.OK, "duplicate");
        }
        try {
            WebhookService.Outcome outcome = service.handle(event, payload);
            service.finishDelivery(deliveryId, outcome);
            return reply(HttpStatus.OK, outcome.status().toLowerCase());
        } catch (RuntimeException e) {
            log.error("Webhook {} ({}) failed", deliveryId, event, e);
            service.finishDelivery(deliveryId, new WebhookService.Outcome("FAILED",
                    e.getClass().getSimpleName(), null));
            return reply(HttpStatus.INTERNAL_SERVER_ERROR, "failed");
        }
    }

    private static ResponseEntity<Map<String, String>> reply(HttpStatus status, String text) {
        return ResponseEntity.status(status).body(Map.of("status", text));
    }
}
