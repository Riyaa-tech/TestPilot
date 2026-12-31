package io.testpilot.analyzer.select;

import io.testpilot.analyzer.UpdateAnalysis;
import io.testpilot.analyzer.change.ChangeSet;
import io.testpilot.analyzer.change.ChangedClass;
import io.testpilot.analyzer.features.TestFeatures;
import io.testpilot.analyzer.java.DependencyGraph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The test selection policy.
 *
 * <ol>
 *   <li>Run everything if selection can't be done reliably: a build file changed, a changed file
 *       could not be read, or resources under src/ changed.</li>
 *   <li>Run nothing if no behaviour changed (only comments, imports, docs).</li>
 *   <li>Always run test classes that were themselves added or changed.</li>
 *   <li>Run the tests the ML model scores at or above the threshold (0.5).</li>
 *   <li>Low confidence, expand with dependency analysis:
 *     <ul>
 *       <li>a test the model is unsure about (score from 0.05 up to the threshold) that reaches a
 *           changed class in the dependency graph is added;</li>
 *       <li>a changed class that no selected test reaches gets every test that reaches it.</li>
 *     </ul></li>
 *   <li>If a changed class is reached by no test at all, run everything (last resort).</li>
 *   <li>If the model is unavailable, select by dependency analysis alone.</li>
 * </ol>
 */
public final class TestSelector {

    public static final double DEFAULT_THRESHOLD = 0.5;
    /** Below the threshold but at or above this, the model is "unsure": dependency analysis decides. */
    public static final double DEFAULT_EXPAND_FLOOR = 0.05;

    private final double threshold;
    private final double expandFloor;

    public TestSelector(double threshold, double expandFloor) {
        this.threshold = threshold;
        this.expandFloor = expandFloor;
    }

    public TestSelector() {
        this(DEFAULT_THRESHOLD, DEFAULT_EXPAND_FLOOR);
    }

    public Selection select(UpdateAnalysis analysis, Scorer scorer) {
        ChangeSet changes = analysis.changes();
        Map<String, TestFeatures> features = analysis.features();
        int total = features.size();

        Map<String, Double> scores = null;
        String modelVersion = "none";
        String modelProblem = null;
        if (scorer != null && !features.isEmpty()) {
            try {
                scores = scorer.score(features.values());
                modelVersion = scorer.version();
            } catch (Exception e) {
                modelProblem = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        } else if (scorer == null) {
            modelProblem = "no model configured";
        }

        final Map<String, Double> modelScores = scores;
        String fullReason = fullSuiteReason(analysis);
        if (fullReason != null) {
            return full(fullReason, features, scores, total, modelVersion);
        }
        if (changes.behavioural().isEmpty()) {
            return new Selection(Selection.Mode.NONE,
                    "No behaviour changed (only comments, imports or non-code files): no tests need to run.",
                    List.of(), total, modelVersion);
        }

        Map<String, SelectedTest> chosen = new LinkedHashMap<>();
        for (ChangedClass t : changes.changedTests()) {
            TestFeatures f = features.get(t.name());
            if (f != null && t.kind() != ChangedClass.Kind.DELETED) {
                chosen.put(t.name(), new SelectedTest(t.name(), f.path(), 1.0,
                        t.kind() == ChangedClass.Kind.ADDED ? "New test class." : "The test class itself changed.",
                        SelectedTest.Source.CHANGED_TEST));
            }
        }
        if (scores != null) {
            for (TestFeatures f : features.values()) {
                double p = scores.getOrDefault(f.testClass(), 0.0);
                if (p >= threshold && !chosen.containsKey(f.testClass())) {
                    chosen.put(f.testClass(), new SelectedTest(f.testClass(), f.path(), p, explain(f, analysis.graph()),
                            SelectedTest.Source.MODEL));
                }
            }
        }

        // Low confidence: tests the model is unsure about that dependency analysis links to the change.
        int unsureAdded = 0;
        if (scores != null) {
            for (TestFeatures f : features.values()) {
                double p = scores.getOrDefault(f.testClass(), 0.0);
                if (p >= expandFloor && p < threshold && !f.reached().isEmpty() && !chosen.containsKey(f.testClass())) {
                    String nearest = f.reached().entrySet().stream().min(Map.Entry.comparingByValue()).orElseThrow().getKey();
                    chosen.put(f.testClass(), new SelectedTest(f.testClass(), f.path(), p,
                            String.format(java.util.Locale.ROOT, "Model confidence low (%.2f); added by dependency analysis: reaches %s, which changed.",
                                    p, chain(f.testClass(), nearest, analysis.graph())),
                            SelectedTest.Source.DEPENDENCY));
                    unsureAdded++;
                }
            }
        }

        // Every changed class must be reached by some selected test; otherwise expand.
        List<String> expandedFor = new ArrayList<>();
        for (ChangedClass c : changes.behaviouralMain()) {
            if (c.kind() == ChangedClass.Kind.DELETED) {
                continue;   // gone from the code: tests that used it had to change too
            }
            List<TestFeatures> reaching = features.values().stream().filter(f -> f.reached().containsKey(c.name()))
                    .sorted(Comparator.comparingInt(f -> f.reached().get(c.name()))).toList();
            if (reaching.isEmpty()) {
                return full(c.simpleName() + " changed but no test reaches it "
                        + (c.kind() == ChangedClass.Kind.ADDED ? "(new code no test uses yet)" : "")
                        + ": running every test as a last resort.", features, scores, total, modelVersion);
            }
            boolean covered = reaching.stream().anyMatch(f -> chosen.containsKey(f.testClass()));
            if (!covered) {
                expandedFor.add(c.simpleName());
                for (TestFeatures f : reaching) {
                    chosen.computeIfAbsent(f.testClass(), k -> new SelectedTest(f.testClass(), f.path(),
                            modelScores == null ? heuristic(f) : modelScores.getOrDefault(f.testClass(), 0.0),
                            "Reaches " + chain(f.testClass(), c.name(), analysis.graph())
                                    + (modelScores == null ? "." : " (added by dependency analysis: the model's confidence was low)."),
                            SelectedTest.Source.DEPENDENCY));
                }
            }
        }

        List<SelectedTest> tests = chosen.values().stream()
                .sorted(Comparator.comparingDouble(SelectedTest::confidence).reversed()
                        .thenComparing(SelectedTest::testClass)).toList();
        if (scores == null) {
            return new Selection(Selection.Mode.EXPANDED, "ML model unavailable (" + modelProblem
                    + "): selected " + tests.size() + " of " + total + " tests by dependency analysis.", tests, total, modelVersion);
        }
        if (!expandedFor.isEmpty() || unsureAdded > 0) {
            List<String> why = new ArrayList<>();
            if (unsureAdded > 0) {
                why.add(unsureAdded + " test" + (unsureAdded == 1 ? "" : "s") + " with low model confidence that reach the change");
            }
            if (!expandedFor.isEmpty()) {
                why.add("every test reaching " + String.join(", ", expandedFor) + " (no confident test covered it)");
            }
            return new Selection(Selection.Mode.EXPANDED, "Selected " + tests.size() + " of " + total
                    + " tests. Dependency analysis added " + String.join("; ", why) + ".", tests, total, modelVersion);
        }
        return new Selection(Selection.Mode.SELECTIVE, "Selected " + tests.size() + " of " + total
                + " tests with model confidence of at least " + threshold + ".", tests, total, modelVersion);
    }

    /** Why the full suite must run, or null if selective testing is possible. */
    static String fullSuiteReason(UpdateAnalysis analysis) {
        ChangeSet c = analysis.changes();
        if (analysis.features().isEmpty()) {
            return "No test classes found in the project sources.";
        }
        if (!c.buildFiles().isEmpty()) {
            return "Build configuration changed (" + String.join(", ", c.buildFiles())
                    + "): dependencies or settings can affect every test.";
        }
        if (!c.parseErrors().isEmpty()) {
            return "Could not parse " + String.join(", ", c.parseErrors().keySet()) + ".";
        }
        if (c.sourcesMissing()) {
            return "The update record does not include every changed source file.";
        }
        if (!c.resourceFiles().isEmpty()) {
            return "Non-Java files under src/ changed (" + String.join(", ", c.resourceFiles())
                    + "): resources can affect any test.";
        }
        return null;
    }

    private Selection full(String reason, Map<String, TestFeatures> features, Map<String, Double> scores,
                           int total, String modelVersion) {
        List<SelectedTest> tests = features.values().stream()
                .map(f -> new SelectedTest(f.testClass(), f.path(), scores == null ? heuristic(f)
                        : scores.getOrDefault(f.testClass(), 0.0), "Full suite: " + reason, SelectedTest.Source.FULL_SUITE))
                .sorted(Comparator.comparingDouble(SelectedTest::confidence).reversed().thenComparing(SelectedTest::testClass))
                .toList();
        return new Selection(Selection.Mode.FULL, reason, tests, total, modelVersion);
    }

    /** Confidence without the model: closer tests and tests calling changed methods score higher. */
    static double heuristic(TestFeatures f) {
        if (f.get("test_changed") > 0) {
            return 1.0;
        }
        double base = f.get("inv_distance");
        return Math.round(base * (f.get("reaches_changed_method_caller") > 0 ? 1.0 : 0.6) * 100) / 100.0;
    }

    /** A short human reason, e.g. "Calls OrderService.calculateTotal, which changed." */
    static String explain(TestFeatures f, DependencyGraph graph) {
        if (!f.changedMethodsCalled().isEmpty()) {
            return "Calls " + String.join(", ", f.changedMethodsCalled()) + ", which changed.";
        }
        if (!f.reached().isEmpty()) {
            Map.Entry<String, Integer> nearest = f.reached().entrySet().stream()
                    .min(Map.Entry.comparingByValue()).orElseThrow();
            return "Reaches " + chain(f.testClass(), nearest.getKey(), graph) + ", which changed.";
        }
        return "Similar to tests affected by earlier changes (model score).";
    }

    static String chain(String test, String target, DependencyGraph graph) {
        List<String> path = graph.path(test, target);
        if (path.size() <= 1) {
            return simple(target);
        }
        return path.subList(1, path.size()).stream().map(TestSelector::simple).collect(Collectors.joining(" -> "));
    }

    static String simple(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }
}
