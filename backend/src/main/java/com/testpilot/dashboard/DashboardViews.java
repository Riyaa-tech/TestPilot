package com.testpilot.dashboard;

import java.time.Instant;
import java.util.List;

/** The JSON shapes the dashboard reads. Read-only: no endpoint changes anything. */
public final class DashboardViews {

    private DashboardViews() {
    }

    /** One line in "my repositories". {@code stage}: learning, shadow or disabled. */
    public record RepositoryItem(long id, String fullName, String role, String stage,
                                 long fullRuns, int fullRunsNeeded, Instant lastRunAt) {
    }

    /** Per selector, over all scored full runs (the {@code shadow_summary} view). */
    public record ShadowSummary(String selector, long evaluatedRuns, long runsWithFailures,
                                long runsWithAMiss, long fullSuiteRuns, long failingClassesCaught,
                                long failingClassesTotal, Double timeShare) {
    }

    /** What the full (or selected) run reported. {@code failed} = failures + errors. */
    public record RunResult(String runKind, int tests, int failed, int skipped, long durationMs) {
    }

    /** One shadow selector's guess for one run, and its score once the full run is in. */
    public record ShadowRun(String selector, boolean fullSuite, int picked, boolean evaluated,
                            Integer failingClasses, Integer caught, Integer classesRun,
                            Integer classesSelected, Long selectedMs, Long totalMs) {
    }

    /** One workflow run in the repository's run list. */
    public record RunItem(long id, Instant createdAt, String sha, String branch, long runId,
                          int runAttempt, String eventName, String decision, String reason,
                          RunResult result, String analysisStatus, List<ShadowRun> shadow) {
    }

    public record RepositoryPage(RepositoryItem repository, List<ShadowSummary> shadowSummary,
                                 List<RunItem> runs, Long nextBefore) {
    }

    /** The change analysis of the run's commit (shared by re-runs of the same commit). */
    public record Analysis(String status, String baseSha, List<String> fullSuiteReasons,
                           List<String> categories, int filesChanged, List<String> impactedTests,
                           int testClassesFound, long analysisMs, String error) {
    }

    /**
     * @param model policy P's own explanation (selector {@code P_shadow} only, else null): its
     *              decision and reason, and the riskiest test classes with their reasons
     */
    public record ShadowDetail(ShadowRun score, List<String> selectedTests, List<String> missedTests,
                               ModelAnswer model) {
    }

    /** Policy P in shadow mode: never used to choose tests. */
    public record ModelAnswer(String modelVersion, String decision, String reason, int testsScored,
                              List<TestRisk> tests) {
    }

    /** e.g. InterestTest, 0.31, selected, ["reaches changed code (distance 1)"]. */
    public record TestRisk(String test, double probability, boolean selected, List<String> reasons) {
    }

    public record ClassResult(String className, String outcome, int tests, int failedTests,
                              long durationMs) {
    }

    public record RunDetail(RepositoryItem repository, RunItem run, String reasonText,
                            Analysis analysis, List<ShadowDetail> shadow, List<ClassResult> classes) {
    }
}
