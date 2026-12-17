package com.testpilot.analyzer.files;

/**
 * One changed file between two snapshots.
 *
 * @param linesAdded   added lines, or -1 if not computed (binary or very large file)
 * @param linesDeleted deleted lines, or -1 if not computed
 */
public record FileChange(String path, Kind kind, FileCategory category, int linesAdded, int linesDeleted) {

    public enum Kind { ADDED, MODIFIED, DELETED }
}
