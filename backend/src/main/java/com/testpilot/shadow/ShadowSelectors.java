package com.testpilot.shadow;

import com.testpilot.analyzer.analysis.ChangeAnalysis;
import com.testpilot.analyzer.analysis.ParseProblem;
import com.testpilot.analyzer.files.FileCategory;
import com.testpilot.analyzer.files.FileChange;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The selectors that run in shadow mode, and the safety rules (policy Layer 0) in front of them.
 * Pure functions: no database, no GitHub, so they are easy to test.
 *
 * <p>The two selectors are the research baselines from docs/05:
 * <ul>
 *   <li>{@code B2_static}: the test classes that statically reach changed code.</li>
 *   <li>{@code B2_B3_history}: those, plus test classes that failed in the repository's last
 *       10 full runs (B3, "recently failing tests fail again").</li>
 * </ul>
 */
public final class ShadowSelectors {

    public static final String B2 = "B2_static";
    public static final String B2_B3 = "B2_B3_history";

    /** Recorded with each analysis, so results from different analyzer setups aren't mixed. */
    public static final String ANALYZER_VERSION = "m9-static-1";

    /** B3's window: failures in the last N full runs (same as RECENT_WINDOW in the research code). */
    public static final int HISTORY_WINDOW = 10;

    private ShadowSelectors() {
    }

    /**
     * Policy Layer 0: reasons why no static selection is trustworthy for this change. Example:
     * {@code pom.xml} changed, so any test may behave differently → run everything.
     *
     * @param oversized files too big to read in either version (their content is unknown)
     */
    public static List<String> fullSuiteReasons(ChangeAnalysis analysis, Set<String> oversized) {
        List<String> reasons = new ArrayList<>();
        firstPath(analysis.fileChanges(), FileCategory.BUILD_FILE)
            .ifPresent(p -> reasons.add("build file changed: " + p));
        firstPath(analysis.fileChanges(), FileCategory.CI_CONFIG)
            .ifPresent(p -> reasons.add("CI configuration changed: " + p));
        List<ParseProblem> unreadable = analysis.changedFileParseProblems();
        if (!unreadable.isEmpty()) {
            reasons.add("changed Java file could not be parsed: " + unreadable.get(0).path());
        }
        analysis.fileChanges().stream()
            .filter(c -> isJava(c.category()) && oversized.contains(c.path())).findFirst()
            .ifPresent(c -> reasons.add("changed Java file too big to analyse: " + c.path()));
        return reasons;
    }

    /** B2: every statically impacted test class, at any distance, sorted. */
    public static List<String> staticSelection(Collection<String> impactedTests) {
        return List.copyOf(new TreeSet<>(impactedTests));
    }

    /** B2 + B3: the static selection plus recently failing test classes, sorted. */
    public static List<String> withHistory(Collection<String> impactedTests,
                                           Collection<String> recentlyFailing) {
        TreeSet<String> all = new TreeSet<>(impactedTests);
        all.addAll(recentlyFailing);
        return List.copyOf(all);
    }

    private static java.util.Optional<String> firstPath(List<FileChange> changes, FileCategory category) {
        return changes.stream().filter(c -> c.category() == category).map(FileChange::path).findFirst();
    }

    private static boolean isJava(FileCategory category) {
        return category == FileCategory.JAVA_MAIN || category == FileCategory.JAVA_TEST;
    }
}
