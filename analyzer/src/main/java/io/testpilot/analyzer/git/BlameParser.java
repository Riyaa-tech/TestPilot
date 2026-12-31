package io.testpilot.analyzer.git;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Parses {@code git blame --porcelain}. Each line starts with a header
 * {@code <sha> <orig-line> <final-line> [<count>]}; the first header of a commit is followed by its
 * details ({@code author}, {@code author-time}, {@code summary}, ...), later ones are not.
 */
public final class BlameParser {

    private static final Pattern HEADER = Pattern.compile("^[0-9a-f]{40} \\d+ \\d+( \\d+)?$");

    private BlameParser() {
    }

    public static List<BlameLine> parse(String path, String porcelain) {
        List<BlameLine> lines = new ArrayList<>();
        Map<String, String[]> commits = new HashMap<>();   // sha -> author, time, summary
        String sha = null;
        int line = 0;
        String[] details = null;
        for (String row : porcelain.split("\n")) {
            if (HEADER.matcher(row).matches()) {
                String[] parts = row.split(" ");
                sha = parts[0];
                line = Integer.parseInt(parts[2]);
                details = commits.computeIfAbsent(sha, k -> new String[] {"", "0", ""});
            } else if (details != null && row.startsWith("author ")) {
                details[0] = row.substring(7);
            } else if (details != null && row.startsWith("author-time ")) {
                details[1] = row.substring(12).trim();
            } else if (details != null && row.startsWith("summary ")) {
                details[2] = row.substring(8);
            } else if (row.startsWith("\t") && sha != null) {
                long seconds;
                try {
                    seconds = Long.parseLong(details[1]);
                } catch (NumberFormatException e) {
                    seconds = 0;
                }
                lines.add(new BlameLine(path, line, sha, details[0], Instant.ofEpochSecond(seconds), details[2]));
            }
        }
        return lines;
    }
}
