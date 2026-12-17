package com.testpilot.analyzer.analysis;

import com.testpilot.analyzer.graph.DependencyGraph.EdgeKind;
import java.util.List;

/**
 * A test class that statically depends on changed code.
 *
 * @param distance  0 = the test itself changed; 1 = it uses a changed class directly; 2+ = indirectly
 * @param path      the shortest chain from the test to a changed class, e.g.
 *                  [LoanServiceTest, LoanService, InterestCalculator]. Used for explanations.
 * @param edgeKinds the kind of each step in {@code path} (one fewer than path entries)
 * @param fromOldVersion true if the chain was found in the old version (the changed class was deleted)
 */
public record TestImpact(
    String testFqn,
    int distance,
    List<String> path,
    List<EdgeKind> edgeKinds,
    boolean fromOldVersion) {
}
