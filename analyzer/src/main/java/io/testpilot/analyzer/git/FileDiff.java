package io.testpilot.analyzer.git;

import java.util.List;

/**
 * The changes to one file. {@code oldPath} is null for an added file, {@code newPath} is null for a
 * deleted file; both are set (and differ) for a renamed file.
 */
public record FileDiff(String oldPath, String newPath, List<Hunk> hunks) {

    public enum Status { ADDED, DELETED, MODIFIED, RENAMED }

    public String path() {
        return newPath != null ? newPath : oldPath;
    }

    public Status status() {
        if (oldPath == null) {
            return Status.ADDED;
        }
        if (newPath == null) {
            return Status.DELETED;
        }
        return oldPath.equals(newPath) ? Status.MODIFIED : Status.RENAMED;
    }

    public int linesAdded() {
        return hunks.stream().mapToInt(h -> h.added().size()).sum();
    }

    public int linesRemoved() {
        return hunks.stream().mapToInt(h -> h.removed().size()).sum();
    }
}
