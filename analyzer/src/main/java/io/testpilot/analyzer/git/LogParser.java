package io.testpilot.analyzer.git;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Parses {@code git log --format=%H%x1f%P%x1f%an%x1f%ae%x1f%aI%x1f%s%x1e}: fields separated by the
 * unit separator (0x1f), commits by the record separator (0x1e). Newest commit first, as git prints.
 */
public final class LogParser {

    private LogParser() {
    }

    public static List<Commit> parse(String log) {
        List<Commit> commits = new ArrayList<>();
        for (String entry : log.split("\u001e")) {
            String[] f = entry.strip().split("\u001f", -1);
            if (f.length < 6 || f[0].isBlank()) {
                continue;
            }
            OffsetDateTime date;
            try {
                date = OffsetDateTime.parse(f[4]);
            } catch (DateTimeParseException e) {
                date = null;
            }
            List<String> parents = f[1].isBlank() ? List.of() : Arrays.asList(f[1].trim().split(" "));
            commits.add(new Commit(f[0].trim(), parents, f[2], f[3], date, f[5]));
        }
        return commits;
    }
}
