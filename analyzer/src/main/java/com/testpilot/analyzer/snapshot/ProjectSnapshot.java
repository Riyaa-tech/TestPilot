package com.testpilot.analyzer.snapshot;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;

/**
 * The files of a project at one version (for example one Git commit).
 *
 * <p>The analyzer only works through this interface, so the same analysis runs on a local Git
 * clone (research pipeline), a folder on disk (tests), or files fetched from the GitHub API
 * (backend, M7).
 */
public interface ProjectSnapshot {

    /** A short label for reports, for example a commit SHA. */
    String label();

    /** All file paths, relative to the project root, with forward slashes. */
    Set<String> paths();

    /**
     * An identifier of the file content. Two files with the same id have the same bytes, so the
     * analyzer can skip comparing or re-parsing them. For Git this is the blob id.
     */
    String contentId(String path);

    /** Raw bytes of a file, or empty if the path does not exist. */
    Optional<byte[]> readBytes(String path);

    /** File content as UTF-8 text, or empty if the path does not exist. */
    default Optional<String> readText(String path) {
        return readBytes(path).map(bytes -> new String(bytes, StandardCharsets.UTF_8));
    }
}
