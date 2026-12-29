package com.testpilot.analyzer.cli;

import com.testpilot.analyzer.analysis.ChangeAnalysis;
import com.testpilot.analyzer.analysis.ChangeAnalyzer;
import com.testpilot.analyzer.files.FileCategory;
import com.testpilot.analyzer.files.FileChange;
import com.testpilot.analyzer.graph.DependencyGraph.EdgeKind;
import com.testpilot.analyzer.snapshot.GitCommitSnapshot;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.eclipse.jgit.lib.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Batch mode: analyse many commit pairs of one repository in one process, writing one compact
 * JSON line per pair. Parsed files are reused across pairs (see {@link ChangeAnalyzer}), so
 * neighbouring commits cost a fraction of a single run.
 *
 * <p>Input file, one pair per line ({@code #} starts a comment):
 * <pre>
 *   job-123  9f2c...  a71b...
 * </pre>
 * A pair that fails (unknown commit, corrupt object) produces {@code "ok": false} and the batch
 * goes on: one bad commit must not lose thousands of good results.
 */
public final class BatchAnalysis {

    /** One output line. */
    record Line(String id, String base, String head, boolean ok, String error, String analyzerVersion,
                Compact result) {
    }

    /** The parts of a {@link ChangeAnalysis} the research pipeline needs, kept small. */
    public record Compact(
        boolean complete,
        List<String> categories,
        int filesChanged,
        int javaMainFilesChanged,
        int javaTestFilesChanged,
        int linesAdded,
        int linesDeleted,
        int changedTypes,
        int unreachedChangedTypes,
        int unmappedFiles,
        int parseProblems,
        int changedParseProblems,
        int testClasses,
        ChangeAnalysis.Stats stats,
        List<Impact> impacted) {
    }

    /** @param viaSubtype the shortest path to a changed class uses at least one SUBTYPE edge */
    public record Impact(String test, int distance, boolean viaSubtype) {
    }

    private BatchAnalysis() {
    }

    public static Compact compact(ChangeAnalysis analysis) {
        int added = 0;
        int deleted = 0;
        int mainFiles = 0;
        int testFiles = 0;
        for (FileChange change : analysis.fileChanges()) {
            added += Math.max(0, change.linesAdded());
            deleted += Math.max(0, change.linesDeleted());
            mainFiles += change.category() == FileCategory.JAVA_MAIN ? 1 : 0;
            testFiles += change.category() == FileCategory.JAVA_TEST ? 1 : 0;
        }
        List<Impact> impacted = analysis.impactedTests().stream()
            .map(t -> new Impact(t.testFqn(), t.distance(), t.edgeKinds().contains(EdgeKind.SUBTYPE)))
            .toList();
        return new Compact(analysis.complete(),
            analysis.categories().stream().map(Enum::name).sorted().toList(),
            analysis.fileChanges().size(), mainFiles, testFiles, added, deleted,
            analysis.changedTypes().size(), analysis.unreachedChangedTypes().size(),
            analysis.unmappedFiles().size(), analysis.parseProblems().size(),
            analysis.changedFileParseProblems().size(),
            analysis.testClasses().size(), analysis.stats(), impacted);
    }

    static List<String[]> readPairs(Path file) throws IOException {
        List<String[]> pairs = new ArrayList<>();
        for (String raw : Files.readAllLines(file)) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length != 3) {
                throw new IllegalArgumentException("expected 'id base head', got: " + line);
            }
            pairs.add(parts);
        }
        return pairs;
    }

    /** Returns the number of pairs that failed. */
    static int run(Repository repository, List<String[]> pairs, ChangeAnalyzer analyzer, Path out)
            throws IOException {
        var mapper = JsonMapper.builder().build();
        int failed = 0;
        try (BufferedWriter writer = Files.newBufferedWriter(out)) {
            for (String[] pair : pairs) {
                Line line;
                try {
                    var base = GitCommitSnapshot.at(repository, pair[1]);
                    var head = GitCommitSnapshot.at(repository, pair[2]);
                    line = new Line(pair[0], pair[1], pair[2], true, null, AnalyzerCli.version(),
                        compact(analyzer.analyze(base, head)));
                } catch (RuntimeException e) {
                    failed++;
                    line = new Line(pair[0], pair[1], pair[2], false, String.valueOf(e.getMessage()),
                        AnalyzerCli.version(), null);
                }
                writer.write(mapper.writeValueAsString(line));
                writer.newLine();
                writer.flush();
            }
        }
        return failed;
    }
}
