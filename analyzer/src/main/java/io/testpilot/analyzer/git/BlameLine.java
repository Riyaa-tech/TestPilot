package io.testpilot.analyzer.git;

import java.time.Instant;

/** Who last changed a line before this update: from {@code git blame --porcelain} of the old version. */
public record BlameLine(String path, int line, String sha, String author, Instant time, String summary) {
}
