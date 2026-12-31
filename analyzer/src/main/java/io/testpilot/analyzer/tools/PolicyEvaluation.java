package io.testpilot.analyzer.tools;

import io.testpilot.analyzer.UpdateAnalysis;
import io.testpilot.analyzer.UpdateAnalyzer;
import io.testpilot.analyzer.features.TestFeatures;
import io.testpilot.analyzer.select.Scorer;
import io.testpilot.analyzer.select.SelectedTest;
import io.testpilot.analyzer.select.Selection;
import io.testpilot.analyzer.select.TestSelector;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Runs the real selection policy on every labelled update and compares what it selects with the
 * tests the update really affects (JaCoCo ground truth).
 *
 * <pre>java -cp ... io.testpilot.analyzer.tools.PolicyEvaluation datasets/data ml/reports/predictions.csv ml/reports/policy.json</pre>
 *
 * The predictions file holds out-of-fold model scores (id,test_class,probability): each update is
 * scored by a model that never saw its domain during training.
 *
 * <p>Compared strategies: the full policy; the model alone (threshold, no expansion, no fallback);
 * dependency analysis alone; and running every test.
 */
public final class PolicyEvaluation {

    private PolicyEvaluation() {
    }

    public static void main(String[] args) throws IOException {
        List<Dataset.Row> rows = Dataset.read(Path.of(args[0]));
        Map<String, Map<String, Double>> predictions = readPredictions(Path.of(args[1]));
        double threshold = args.length > 3 ? Double.parseDouble(args[3]) : TestSelector.DEFAULT_THRESHOLD;
        TestSelector selector = new TestSelector(threshold, TestSelector.DEFAULT_EXPAND_FLOOR);

        Map<String, Stats> overall = new LinkedHashMap<>();
        Map<String, Map<String, Stats>> byType = new TreeMap<>();
        Map<String, Integer> modes = new TreeMap<>();
        for (Dataset.Row r : rows) {
            if (!r.compiled()) {
                continue;
            }
            UpdateAnalysis a = UpdateAnalyzer.analyze(r.record());
            Map<String, Double> p = predictions.get(r.id());
            Scorer scorer = p == null ? null : new FixedScorer(p);
            Selection policy = selector.select(a, scorer);
            modes.merge(policy.mode().name(), 1, Integer::sum);
            Map<String, Set<String>> picks = new LinkedHashMap<>();
            picks.put("policy", names(policy));
            picks.put("model_only", modelOnly(a, p, threshold));
            picks.put("dependency_only", names(selector.select(a, null)));
            picks.put("full_suite", new HashSet<>(a.features().keySet()));
            for (Map.Entry<String, Set<String>> e : picks.entrySet()) {
                overall.computeIfAbsent(e.getKey(), k -> new Stats()).add(r, e.getValue());
                byType.computeIfAbsent(r.changeType(), k -> new LinkedHashMap<>())
                        .computeIfAbsent(e.getKey(), k -> new Stats()).add(r, e.getValue());
            }
        }
        StringBuilder json = new StringBuilder("{\n  \"threshold\": ").append(threshold)
                .append(",\n  \"policyModes\": ").append(mapJson(modes)).append(",\n  \"overall\": {");
        appendStats(json, overall, "    ");
        json.append("\n  },\n  \"byChangeType\": {");
        boolean first = true;
        for (Map.Entry<String, Map<String, Stats>> e : byType.entrySet()) {
            json.append(first ? "" : ",").append("\n    \"").append(e.getKey()).append("\": {");
            appendStats(json, e.getValue(), "      ");
            json.append("\n    }");
            first = false;
        }
        json.append("\n  }\n}\n");
        Path out = Path.of(args[2]);
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.writeString(out, json);

        System.out.printf("%-16s %8s %10s %10s %10s %8s%n", "strategy", "updates", "safe", "recall", "selected", "full");
        overall.forEach((k, s) -> System.out.printf("%-16s %8d %9.1f%% %9.1f%% %9.1f%% %7.1f%%%n", k, s.updates,
                100 * s.safeRate(), 100 * s.recall(), 100 * s.selectedShare(), 100 * s.fullRate()));
        System.out.println("policy modes: " + modes);
        System.out.println("\nby change type (policy):");
        byType.forEach((k, m) -> {
            Stats s = m.get("policy");
            System.out.printf("  %-20s %4d updates  safe %5.1f%%  recall %5.1f%%  selected %5.1f%%  full %5.1f%%%n",
                    k, s.updates, 100 * s.safeRate(), 100 * s.recall(), 100 * s.selectedShare(), 100 * s.fullRate());
        });
    }

    static Set<String> names(Selection s) {
        Set<String> out = new HashSet<>();
        s.tests().stream().map(SelectedTest::testClass).forEach(out::add);
        return out;
    }

    static Set<String> modelOnly(UpdateAnalysis a, Map<String, Double> p, double threshold) {
        Set<String> out = new HashSet<>();
        a.changes().changedTests().forEach(t -> out.add(t.name()));
        if (p != null) {
            p.forEach((k, v) -> {
                if (v >= threshold && a.features().containsKey(k)) {
                    out.add(k);
                }
            });
        }
        return out;
    }

    static Map<String, Map<String, Double>> readPredictions(Path path) throws IOException {
        Map<String, Map<String, Double>> out = new HashMap<>();
        List<String> lines = Files.readAllLines(path);
        for (String line : lines.subList(1, lines.size())) {
            String[] f = line.split(",");
            out.computeIfAbsent(f[0], k -> new HashMap<>()).put(f[1], Double.parseDouble(f[2]));
        }
        return out;
    }

    private static void appendStats(StringBuilder json, Map<String, Stats> stats, String indent) {
        boolean first = true;
        for (Map.Entry<String, Stats> e : stats.entrySet()) {
            Stats s = e.getValue();
            json.append(first ? "" : ",").append('\n').append(indent).append('"').append(e.getKey()).append("\": ")
                    .append(String.format(java.util.Locale.ROOT,
                            "{\"updates\": %d, \"safeRate\": %.4f, \"recall\": %.4f, \"selectedShare\": %.4f, "
                                    + "\"fullSuiteRate\": %.4f, \"missedTests\": %d, \"affectedTests\": %d}",
                            s.updates, s.safeRate(), s.recall(), s.selectedShare(), s.fullRate(), s.missed, s.affected));
            first = false;
        }
    }

    private static String mapJson(Map<String, Integer> m) {
        StringBuilder sb = new StringBuilder("{");
        m.forEach((k, v) -> sb.append(sb.length() > 1 ? ", " : "").append('"').append(k).append("\": ").append(v));
        return sb.append('}').toString();
    }

    /** Totals for one strategy. "Safe" = the selection contains every affected test. */
    static final class Stats {
        int updates;
        int safe;
        int full;
        long affected;
        long missed;
        double selectedShareSum;

        void add(Dataset.Row r, Set<String> selected) {
            updates++;
            int miss = 0;
            for (String t : r.affected()) {
                if (!selected.contains(t)) {
                    miss++;
                }
            }
            affected += r.affected().size();
            missed += miss;
            safe += miss == 0 ? 1 : 0;
            int all = r.allTests().size();
            full += selected.size() >= all ? 1 : 0;
            selectedShareSum += all == 0 ? 0 : (double) Math.min(selected.size(), all) / all;
        }

        double safeRate() {
            return updates == 0 ? 0 : (double) safe / updates;
        }

        double recall() {
            return affected == 0 ? 1 : 1 - (double) missed / affected;
        }

        double selectedShare() {
            return updates == 0 ? 0 : selectedShareSum / updates;
        }

        double fullRate() {
            return updates == 0 ? 0 : (double) full / updates;
        }
    }

    record FixedScorer(Map<String, Double> scores) implements Scorer {
        @Override
        public Map<String, Double> score(Collection<TestFeatures> tests) {
            return scores;
        }

        @Override
        public String version() {
            return "out-of-fold";
        }
    }
}
