package com.testpilot.analyzer.analysis;

import com.testpilot.analyzer.graph.DependencyGraph;
import com.testpilot.analyzer.graph.DependencyGraph.EdgeKind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Static test impact: which tests can reach a changed class through the dependency graph.
 *
 * <p>It runs one breadth-first search backwards from all changed classes at once ("who depends
 * on this?"). Breadth-first search visits nearer classes first, so each test gets its shortest
 * distance and one shortest explanation path.
 */
final class ImpactAnalyzer {

    private ImpactAnalyzer() {
    }

    static List<TestImpact> impactedTests(DependencyGraph graph, Collection<String> changedTypes,
                                          Collection<String> testClasses, boolean fromOldVersion) {
        Map<String, Integer> distance = new HashMap<>();
        Map<String, String> towardsChange = new HashMap<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        for (String changed : changedTypes) {
            if (graph.nodes().contains(changed) && distance.putIfAbsent(changed, 0) == null) {
                queue.add(changed);
            }
        }
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (String dependent : graph.dependentsOf(current).keySet()) {
                if (!distance.containsKey(dependent)) {
                    distance.put(dependent, distance.get(current) + 1);
                    towardsChange.put(dependent, current);
                    queue.add(dependent);
                }
            }
        }

        List<TestImpact> impacts = new ArrayList<>();
        for (String test : testClasses) {
            Integer d = distance.get(test);
            if (d == null) {
                continue;
            }
            List<String> path = new ArrayList<>();
            List<EdgeKind> kinds = new ArrayList<>();
            String step = test;
            path.add(step);
            while (towardsChange.containsKey(step)) {
                String next = towardsChange.get(step);
                kinds.add(graph.dependenciesOf(step).get(next));
                path.add(next);
                step = next;
            }
            impacts.add(new TestImpact(test, d, List.copyOf(path), List.copyOf(kinds), fromOldVersion));
        }
        return impacts;
    }

    /** All classes that at least one test depends on, directly or indirectly. */
    static Set<String> reachableFromTests(DependencyGraph graph, Collection<String> testClasses) {
        Set<String> seen = new HashSet<>(testClasses);
        ArrayDeque<String> queue = new ArrayDeque<>(testClasses);
        while (!queue.isEmpty()) {
            for (String dependency : graph.dependenciesOf(queue.poll()).keySet()) {
                if (seen.add(dependency)) {
                    queue.add(dependency);
                }
            }
        }
        return seen;
    }
}
