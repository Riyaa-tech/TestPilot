package io.testpilot.analyzer.features;

import io.testpilot.analyzer.change.ChangeSet;
import io.testpilot.analyzer.change.ChangedClass;
import io.testpilot.analyzer.java.ClassInfo;
import io.testpilot.analyzer.java.DependencyGraph;
import io.testpilot.analyzer.java.SourceIndex;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Computes the features of every test class for one update. The same code produces the training
 * data (datasets) and the live input to the model (backend), so the two cannot drift apart.
 *
 * <p>Example: a change to {@code OrderService.calculateTotal()} gives {@code OrderServiceTest}
 * {@code min_distance=1}, {@code direct_reference=1}, {@code calls_changed_method=1},
 * {@code name_match=1}; {@code PaymentServiceTest}, which never reaches OrderService, gets
 * {@code reachable=0}.
 */
public final class FeatureExtractor {

    public static final List<String> NAMES = List.of(
            "test_changed",               // the test class itself was added or changed
            "reachable",                  // the test reaches a changed class in the dependency graph
            "min_distance",               // shortest distance to a changed class (10 = not reachable)
            "inv_distance",               // 1 / min_distance (0 = not reachable)
            "reached_changed_count",      // how many changed classes it reaches
            "reached_changed_fraction",   // ... as a share of all changed classes
            "direct_reference",           // it uses a changed class directly
            "calls_changed_method",       // it calls a changed method by name
            "reaches_changed_method_caller", // it is, or reaches, a class that calls a changed method
            "name_match",                 // its name matches a changed class (OrderServiceTest ~ OrderService)
            "changed_classes",            // number of changed classes in the update
            "changed_lines_log",          // log(1 + changed lines)
            "new_classes_only",           // every changed class is new
            "max_dependents_log",         // log(1 + classes depending on the most-used changed class)
            "test_reach_log",             // log(1 + classes the test reaches)
            "changed_methods");           // number of changed methods

    private static final int UNREACHABLE = 10;

    private FeatureExtractor() {
    }

    public static Map<String, TestFeatures> extract(SourceIndex index, DependencyGraph graph, ChangeSet changes) {
        List<ChangedClass> changed = changes.behaviouralMain().stream()
                .filter(c -> c.kind() != ChangedClass.Kind.DELETED).toList();
        Set<String> changedTestNames = new HashSet<>();
        changes.changedTests().forEach(c -> changedTestNames.add(c.name()));
        Set<String> changedMethodNames = new HashSet<>();
        changed.forEach(c -> c.methods().stream().filter(m -> !m.equals("<init>")).forEach(changedMethodNames::add));

        // Classes that call a changed method of a changed class they use: the "callers".
        Set<String> callers = new HashSet<>();
        for (ChangedClass c : changed) {
            for (String user : graph.usedBy(c.name())) {
                ClassInfo u = index.get(user);
                if (u != null && c.methods().stream().anyMatch(u.calledMethods()::contains)) {
                    callers.add(user);
                }
            }
            if (c.methods().contains("<init>")) {
                callers.addAll(graph.usedBy(c.name()));
            }
        }
        int maxDependents = changed.stream().mapToInt(c -> graph.dependents(c.name())).max().orElse(0);
        boolean newOnly = !changed.isEmpty() && changed.stream().allMatch(c -> c.kind() == ChangedClass.Kind.ADDED);
        int methodCount = changed.stream().mapToInt(c -> c.methods().size()).sum();

        Map<String, TestFeatures> out = new LinkedHashMap<>();
        for (ClassInfo test : index.tests()) {
            Map<String, Integer> dist = graph.distancesFrom(test.name());
            Map<String, Integer> reached = new TreeMap<>();
            for (ChangedClass c : changed) {
                Integer d = dist.get(c.name());
                if (d != null) {
                    reached.put(c.name(), d);
                }
            }
            int min = reached.values().stream().mapToInt(Integer::intValue).min().orElse(UNREACHABLE);
            List<String> called = new ArrayList<>();
            for (ChangedClass c : changed) {
                if (dist.containsKey(c.name())) {
                    c.methods().stream().filter(test.calledMethods()::contains)
                            .forEach(m -> called.add(c.simpleName() + "." + m));
                }
            }
            boolean reachesCaller = callers.contains(test.name()) || callers.stream().anyMatch(dist::containsKey);
            String base = test.simpleName().replaceAll("(Tests?|IT)$", "");
            boolean nameMatch = changed.stream().anyMatch(c -> !base.isEmpty()
                    && (base.equals(c.simpleName()) || base.startsWith(c.simpleName()) || c.simpleName().startsWith(base)));
            double[] v = {
                changedTestNames.contains(test.name()) ? 1 : 0,
                reached.isEmpty() ? 0 : 1,
                min,
                reached.isEmpty() ? 0 : 1.0 / Math.max(min, 1),
                reached.size(),
                changed.isEmpty() ? 0 : (double) reached.size() / changed.size(),
                reached.containsValue(1) ? 1 : 0,
                called.size(),
                reachesCaller ? 1 : 0,
                nameMatch ? 1 : 0,
                changed.size(),
                Math.log1p(changes.linesChanged()),
                newOnly ? 1 : 0,
                Math.log1p(maxDependents),
                Math.log1p(dist.size() - 1),
                methodCount,
            };
            out.put(test.name(), new TestFeatures(test.name(), test.path(), v, reached, List.copyOf(called)));
        }
        return out;
    }
}
