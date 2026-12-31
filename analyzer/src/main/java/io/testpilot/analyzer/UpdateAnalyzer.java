package io.testpilot.analyzer;

import io.testpilot.analyzer.change.ChangeAnalyzer;
import io.testpilot.analyzer.change.ChangeSet;
import io.testpilot.analyzer.features.FeatureExtractor;
import io.testpilot.analyzer.git.BlameLine;
import io.testpilot.analyzer.git.BlameParser;
import io.testpilot.analyzer.git.DiffParser;
import io.testpilot.analyzer.git.FileDiff;
import io.testpilot.analyzer.git.LogParser;
import io.testpilot.analyzer.java.DependencyGraph;
import io.testpilot.analyzer.java.SourceIndex;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Reads an update record: git log, diff and blame output, then the Java sources. */
public final class UpdateAnalyzer {

    private UpdateAnalyzer() {
    }

    public static UpdateAnalysis analyze(UpdateRecord record) {
        List<FileDiff> diffs = DiffParser.parse(record.git().diff());
        List<BlameLine> blame = new ArrayList<>();
        for (Map.Entry<String, String> e : record.git().blame().entrySet()) {
            blame.addAll(BlameParser.parse(e.getKey(), e.getValue()));
        }
        SourceIndex index = SourceIndex.build(record.files());
        DependencyGraph graph = new DependencyGraph(index);
        ChangeSet changes = ChangeAnalyzer.analyze(diffs, index, record.files());
        return new UpdateAnalysis(record, LogParser.parse(record.git().log()), diffs, List.copyOf(blame), index, graph,
                changes, FeatureExtractor.extract(index, graph, changes));
    }
}
