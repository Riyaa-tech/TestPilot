package io.testpilot.analyzer.git;

import java.util.List;

/**
 * One hunk of a unified diff made with {@code -U0}: which lines were removed from the old version
 * and which lines were added in the new version. Example: {@code @@ -12,2 +12,3 @@} removes old
 * lines 12-13 and adds new lines 12-14.
 */
public record Hunk(int oldStart, int oldCount, int newStart, int newCount, List<String> removed, List<String> added) {

    public int oldEnd() {
        return oldStart + oldCount - 1;
    }

    public int newEnd() {
        return newStart + newCount - 1;
    }
}
