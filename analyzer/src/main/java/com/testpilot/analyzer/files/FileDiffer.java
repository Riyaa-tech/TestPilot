package com.testpilot.analyzer.files;

import com.testpilot.analyzer.snapshot.ProjectSnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import org.eclipse.jgit.diff.DiffAlgorithm;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.EditList;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.diff.RawTextComparator;

/**
 * Lists the files that differ between two snapshots, using content ids so unchanged files are
 * never read. Renames are reported as DELETED + ADDED (simple and always correct for impact
 * analysis, because the classes involved are analysed either way).
 */
public final class FileDiffer {

    /** Files larger than this are not line-diffed (line counts become -1). */
    private static final int MAX_DIFF_BYTES = 1_000_000;

    private FileDiffer() {
    }

    public static List<FileChange> diff(ProjectSnapshot base, ProjectSnapshot head) {
        return diff(base, head, SourceLayout.CONVENTIONAL);
    }

    public static List<FileChange> diff(ProjectSnapshot base, ProjectSnapshot head, SourceLayout layout) {
        var allPaths = new TreeSet<String>();
        allPaths.addAll(base.paths());
        allPaths.addAll(head.paths());

        List<FileChange> changes = new ArrayList<>();
        for (String path : allPaths) {
            boolean inBase = base.paths().contains(path);
            boolean inHead = head.paths().contains(path);
            FileCategory category = FileClassifier.classify(path, layout);

            if (inBase && inHead) {
                if (!Objects.equals(base.contentId(path), head.contentId(path))) {
                    int[] counts = lineCounts(base.readBytes(path).orElse(new byte[0]),
                        head.readBytes(path).orElse(new byte[0]));
                    changes.add(new FileChange(path, FileChange.Kind.MODIFIED, category, counts[0], counts[1]));
                }
            } else if (inHead) {
                int[] counts = lineCounts(new byte[0], head.readBytes(path).orElse(new byte[0]));
                changes.add(new FileChange(path, FileChange.Kind.ADDED, category, counts[0], counts[1]));
            } else {
                int[] counts = lineCounts(base.readBytes(path).orElse(new byte[0]), new byte[0]);
                changes.add(new FileChange(path, FileChange.Kind.DELETED, category, counts[0], counts[1]));
            }
        }
        return changes;
    }

    /** Returns {added, deleted} using Git's histogram diff, or {-1, -1} for binary/huge files. */
    static int[] lineCounts(byte[] oldBytes, byte[] newBytes) {
        if (oldBytes.length > MAX_DIFF_BYTES || newBytes.length > MAX_DIFF_BYTES
                || RawText.isBinary(oldBytes) || RawText.isBinary(newBytes)) {
            return new int[] {-1, -1};
        }
        EditList edits = DiffAlgorithm.getAlgorithm(DiffAlgorithm.SupportedAlgorithm.HISTOGRAM)
            .diff(RawTextComparator.DEFAULT, new RawText(oldBytes), new RawText(newBytes));
        int added = 0;
        int deleted = 0;
        for (Edit edit : edits) {
            added += edit.getLengthB();
            deleted += edit.getLengthA();
        }
        return new int[] {added, deleted};
    }
}
