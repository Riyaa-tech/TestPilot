package com.testpilot.analyzer.cli;

import com.testpilot.analyzer.analysis.ChangeAnalysis;
import com.testpilot.analyzer.analysis.ChangeAnalyzer;
import com.testpilot.analyzer.files.SourceLayout;
import com.testpilot.analyzer.snapshot.DirectorySnapshot;
import com.testpilot.analyzer.snapshot.GitCommitSnapshot;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.jgit.api.Git;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Command-line entry point, used by the research pipeline to analyse many commits.
 *
 * <pre>
 *   java -jar testpilot-analyzer-cli.jar --repo /path/to/clone --base abc123 --head def456 [--out result.json] [--pretty]
 *   java -jar testpilot-analyzer-cli.jar --base-dir /path/v1 --head-dir /path/v2
 * </pre>
 *
 * Exit codes: 0 = analysed, 1 = analysis failed, 2 = wrong arguments.
 */
public final class AnalyzerCli {

    static final String USAGE = """
        Usage:
          --repo <git dir> --base <revision> --head <revision>   analyse two commits of a local Git repository
          --base-dir <dir> --head-dir <dir>                       analyse two folders
          --repo <git dir> --pairs <file> --out <file.jsonl>      batch: one 'id base head' per line
        Options:
          --out <file>   write JSON to a file instead of standard output
          --pretty       indent the JSON
          --test-dirs <a,b>  extra test source folders for non-standard layouts (e.g. tests)
          --no-subtype-edges research ablation: dependency graph with USES edges only
        """;

    /** Output wrapper: the analyzer version is recorded with every result (dataset provenance). */
    public record Output(String analyzerVersion, ChangeAnalysis analysis) {
    }

    private AnalyzerCli() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        Map<String, String> options = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg.equals("--pretty") || arg.equals("--no-subtype-edges")) {
                options.put(arg, "true");
            } else if (arg.startsWith("--") && i + 1 < args.length) {
                options.put(arg, args[++i]);
            } else {
                err.println("Unknown or incomplete argument: " + arg);
                err.print(USAGE);
                return 2;
            }
        }

        boolean batchMode = options.containsKey("--repo") && options.containsKey("--pairs");
        if (batchMode) {
            return runBatch(options, err);
        }
        boolean gitMode = options.containsKey("--repo") && options.containsKey("--base") && options.containsKey("--head");
        boolean dirMode = options.containsKey("--base-dir") && options.containsKey("--head-dir");
        if (gitMode == dirMode) {
            err.print(USAGE);
            return 2;
        }

        var layout = new SourceLayout(options.containsKey("--test-dirs")
            ? List.of(options.get("--test-dirs").split(",")) : List.of());

        var analyzer = new ChangeAnalyzer(layout, !options.containsKey("--no-subtype-edges"));
        try {
            ChangeAnalysis analysis;
            if (gitMode) {
                try (Git git = Git.open(Path.of(options.get("--repo")).toFile())) {
                    var base = GitCommitSnapshot.at(git.getRepository(), options.get("--base"));
                    var head = GitCommitSnapshot.at(git.getRepository(), options.get("--head"));
                    analysis = analyzer.analyze(base, head);
                }
            } else {
                Path baseDir = Path.of(options.get("--base-dir"));
                Path headDir = Path.of(options.get("--head-dir"));
                analysis = analyzer.analyze(
                    new DirectorySnapshot(baseDir, baseDir.toString()), new DirectorySnapshot(headDir, headDir.toString()));
            }

            var mapperBuilder = JsonMapper.builder();
            if (options.containsKey("--pretty")) {
                mapperBuilder.enable(SerializationFeature.INDENT_OUTPUT);
            }
            String json = mapperBuilder.build().writeValueAsString(new Output(version(), analysis));
            if (options.containsKey("--out")) {
                Files.writeString(Path.of(options.get("--out")), json);
            } else {
                out.println(json);
            }
            return 0;
        } catch (IOException | RuntimeException e) {
            err.println("Analysis failed: " + e.getMessage());
            return 1;
        }
    }

    private static int runBatch(Map<String, String> options, PrintStream err) {
        if (!options.containsKey("--out")) {
            err.println("--pairs needs --out <file.jsonl>");
            return 2;
        }
        var layout = new SourceLayout(options.containsKey("--test-dirs")
            ? List.of(options.get("--test-dirs").split(",")) : List.of());
        var analyzer = new ChangeAnalyzer(layout, !options.containsKey("--no-subtype-edges"));
        try (Git git = Git.open(Path.of(options.get("--repo")).toFile())) {
            var pairs = BatchAnalysis.readPairs(Path.of(options.get("--pairs")));
            int failed = BatchAnalysis.run(git.getRepository(), pairs, analyzer, Path.of(options.get("--out")));
            err.println("analysed " + (pairs.size() - failed) + " of " + pairs.size() + " pairs");
            return 0;
        } catch (IOException | RuntimeException e) {
            err.println("Batch failed: " + e.getMessage());
            return 1;
        }
    }

    static String version() {
        String version = AnalyzerCli.class.getPackage().getImplementationVersion();
        return version != null ? version : "dev";
    }
}
