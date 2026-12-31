package io.testpilot.analyzer.git;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses the output of {@code git diff -U0 -M} and {@code git diff --name-status -M}. */
public final class DiffParser {

    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@");

    private DiffParser() {
    }

    public static List<FileDiff> parse(String diff) {
        List<FileDiff> files = new ArrayList<>();
        String oldPath = null;
        String newPath = null;
        List<Hunk> hunks = null;
        List<String> removed = null;
        List<String> added = null;
        int[] header = null;
        boolean inFile = false;
        for (String line : diff.split("\n", -1)) {
            if (line.startsWith("diff --git ")) {
                if (inFile) {
                    closeHunk(hunks, header, removed, added);
                    files.add(new FileDiff(oldPath, newPath, List.copyOf(hunks)));
                }
                String[] paths = pathsFromHeader(line);
                oldPath = paths[0];
                newPath = paths[1];
                hunks = new ArrayList<>();
                header = null;
                inFile = true;
            } else if (!inFile) {
                continue;
            } else if (header == null && line.startsWith("--- ")) {
                oldPath = line.equals("--- /dev/null") ? null : strip(line.substring(4), "a/");
            } else if (header == null && line.startsWith("+++ ")) {
                newPath = line.equals("+++ /dev/null") ? null : strip(line.substring(4), "b/");
            } else if (header == null && line.startsWith("new file mode")) {
                oldPath = null;
            } else if (header == null && line.startsWith("deleted file mode")) {
                newPath = null;
            } else if (header == null && line.startsWith("rename from ")) {
                oldPath = line.substring("rename from ".length());
            } else if (header == null && line.startsWith("rename to ")) {
                newPath = line.substring("rename to ".length());
            } else if (line.startsWith("@@")) {
                closeHunk(hunks, header, removed, added);
                Matcher m = HUNK.matcher(line);
                if (m.find()) {
                    header = new int[] {
                        Integer.parseInt(m.group(1)), m.group(2) == null ? 1 : Integer.parseInt(m.group(2)),
                        Integer.parseInt(m.group(3)), m.group(4) == null ? 1 : Integer.parseInt(m.group(4))};
                    removed = new ArrayList<>();
                    added = new ArrayList<>();
                } else {
                    header = null;
                }
            } else if (header != null && line.startsWith("-")) {
                removed.add(line.substring(1));
            } else if (header != null && line.startsWith("+")) {
                added.add(line.substring(1));
            }
        }
        if (inFile) {
            closeHunk(hunks, header, removed, added);
            files.add(new FileDiff(oldPath, newPath, List.copyOf(hunks)));
        }
        return files;
    }

    /** Path -> status letter (A, M, D, R) from {@code git diff --name-status -M}. Renames use the new path. */
    public static Map<String, String> parseNameStatus(String nameStatus) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : nameStatus.split("\n")) {
            String[] parts = line.split("\t");
            if (parts.length >= 2 && !parts[0].isEmpty()) {
                out.put(parts[parts.length - 1], parts[0].substring(0, 1));
            }
        }
        return out;
    }

    private static void closeHunk(List<Hunk> hunks, int[] h, List<String> removed, List<String> added) {
        if (hunks != null && h != null) {
            hunks.add(new Hunk(h[0], h[1], h[2], h[3], List.copyOf(removed), List.copyOf(added)));
        }
    }

    private static String[] pathsFromHeader(String line) {
        String rest = line.substring("diff --git ".length());
        int split = rest.indexOf(" b/");
        if (rest.startsWith("a/") && split > 0) {
            return new String[] {rest.substring(2, split), rest.substring(split + 3)};
        }
        return new String[] {null, null};
    }

    private static String strip(String path, String prefix) {
        String p = path.endsWith("\t") ? path.substring(0, path.length() - 1) : path;
        return p.startsWith(prefix) ? p.substring(prefix.length()) : p;
    }
}
