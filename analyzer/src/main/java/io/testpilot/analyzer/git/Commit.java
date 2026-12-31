package io.testpilot.analyzer.git;

import java.time.OffsetDateTime;
import java.util.List;

/** One commit from {@code git log}. */
public record Commit(String sha, List<String> parents, String author, String email, OffsetDateTime date,
                     String subject) {
}
