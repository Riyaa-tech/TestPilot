package io.testpilot.analyzer.change;

import java.util.Set;

/**
 * A class touched by the update.
 *
 * @param behavioural false when only comments, imports or blank lines changed
 * @param methods methods whose lines changed, e.g. {@code calculateTotal}; {@code <init>} for constructors
 */
public record ChangedClass(String name, String path, Kind kind, boolean test, boolean behavioural,
                           Set<String> methods, int linesChanged) {

    public enum Kind { ADDED, MODIFIED, DELETED, RENAMED }

    public String simpleName() {
        return name.substring(name.lastIndexOf('.') + 1);
    }
}
