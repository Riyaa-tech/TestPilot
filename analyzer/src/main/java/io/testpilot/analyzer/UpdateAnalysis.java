package io.testpilot.analyzer;

import io.testpilot.analyzer.change.ChangeSet;
import io.testpilot.analyzer.features.TestFeatures;
import io.testpilot.analyzer.git.BlameLine;
import io.testpilot.analyzer.git.Commit;
import io.testpilot.analyzer.git.FileDiff;
import io.testpilot.analyzer.java.DependencyGraph;
import io.testpilot.analyzer.java.SourceIndex;

import java.util.List;
import java.util.Map;

/** Everything TestPilot learns from one update record. */
public record UpdateAnalysis(UpdateRecord record, List<Commit> commits, List<FileDiff> diffs, List<BlameLine> blame,
                             SourceIndex index, DependencyGraph graph, ChangeSet changes,
                             Map<String, TestFeatures> features) {
}
