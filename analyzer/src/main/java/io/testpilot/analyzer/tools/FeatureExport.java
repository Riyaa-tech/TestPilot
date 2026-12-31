package io.testpilot.analyzer.tools;

import io.testpilot.analyzer.UpdateAnalysis;
import io.testpilot.analyzer.UpdateAnalyzer;
import io.testpilot.analyzer.features.FeatureExtractor;
import io.testpilot.analyzer.features.TestFeatures;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Writes the training table for the ML model: one row per (update, test class) with the features
 * and the label (1 = the update affects this test, measured with JaCoCo).
 *
 * <pre>java -cp ... io.testpilot.analyzer.tools.FeatureExport datasets/data ml/data/features.csv</pre>
 *
 * Updates that changed a build file are left out: the policy runs every test for them.
 */
public final class FeatureExport {

    private FeatureExport() {
    }

    public static void main(String[] args) throws IOException {
        List<Dataset.Row> rows = Dataset.read(Path.of(args[0]));
        Path out = Path.of(args[1]);
        Files.createDirectories(out.toAbsolutePath().getParent());
        int written = 0;
        int skipped = 0;
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(out, StandardCharsets.UTF_8))) {
            w.println("id,project,domain,change_type,test_class," + String.join(",", FeatureExtractor.NAMES) + ",label");
            for (Dataset.Row r : rows) {
                if (!r.compiled() || r.fullSuiteRequired()) {
                    skipped++;
                    continue;
                }
                UpdateAnalysis a = UpdateAnalyzer.analyze(r.record());
                for (TestFeatures f : a.features().values()) {
                    StringBuilder line = new StringBuilder(String.join(",", r.id(), r.project(), r.domain(),
                            r.changeType(), f.testClass()));
                    for (double v : f.values()) {
                        line.append(',').append(format(v));
                    }
                    line.append(',').append(r.affected().contains(f.testClass()) ? 1 : 0);
                    w.println(line);
                    written++;
                }
            }
        }
        System.out.printf("%d rows from %d updates (%d updates skipped: build change or not compiled)%n",
                written, rows.size() - skipped, skipped);
    }

    static String format(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(java.util.Locale.ROOT, "%.6f", v);
    }
}
