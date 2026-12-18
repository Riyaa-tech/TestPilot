package com.testpilot.selection;

import java.util.List;

/**
 * Decides which tests a workflow run should execute.
 *
 * <p><b>M8 policy ("learning" then "shadow"): always the full suite.</b> Why, from our research:
 * <ul>
 *   <li>A threshold tuned on other projects transfers badly to a new one: same safety, but about
 *       twice the test time (docs/08, claim C10). Each repository needs its own history first.</li>
 *   <li>Full runs give clean labels: every test's real outcome is known, with no "we never ran
 *       it" gaps (docs/01, Problem B).</li>
 * </ul>
 * So a repository goes through two stages:
 * <ol>
 *   <li><b>learning</b>: fewer than {@link #MIN_FULL_RUNS} full runs recorded;</li>
 *   <li><b>shadow</b>: enough history, but selection is not switched on yet. The full suite still
 *       runs, so TestPilot can later check what its selection <i>would</i> have missed.</li>
 * </ol>
 * Example: on its 3rd push, the answer is "FULL, learning: 3 of 20 full runs recorded".
 */
public final class SelectionPolicy {

    public static final String VERSION = "m8-full-1";

    /** Same history requirement as Layer 0 in the research policy (docs/06). */
    public static final int MIN_FULL_RUNS = 20;

    public enum Decision { FULL, EXPANDED, SELECTIVE }

    public record Result(Decision decision, String reason, String message, List<String> tests) {
    }

    private SelectionPolicy() {
    }

    public static Result decide(boolean repositoryEnabled, long fullRunsRecorded) {
        if (!repositoryEnabled) {
            return full("disabled", "TestPilot is turned off for this repository. Running all tests.");
        }
        if (fullRunsRecorded < MIN_FULL_RUNS) {
            return full("learning", "TestPilot is learning this repository: %d of %d full runs recorded. Running all tests."
                    .formatted(fullRunsRecorded, MIN_FULL_RUNS));
        }
        return full("shadow", "Shadow mode: TestPilot records what it would select, but runs all tests.");
    }

    private static Result full(String reason, String message) {
        return new Result(Decision.FULL, reason, message, List.of());
    }
}
