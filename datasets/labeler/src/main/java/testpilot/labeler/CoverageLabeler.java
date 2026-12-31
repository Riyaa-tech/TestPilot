package testpilot.labeler;

import org.jacoco.core.analysis.Analyzer;
import org.jacoco.core.analysis.CoverageBuilder;
import org.jacoco.core.analysis.IClassCoverage;
import org.jacoco.core.analysis.ICounter;
import org.jacoco.core.data.ExecutionDataReader;
import org.jacoco.core.data.ExecutionDataStore;
import org.jacoco.core.data.SessionInfoStore;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/**
 * Usage: java -javaagent:jacocoagent.jar=output=none -cp ... CoverageLabeler out.json versionDir...
 *
 * <p>For every version directory (a project checkout with src/main/java and src/test/java) it writes:
 * whether it compiled, the executable lines of every main source file, and for every test class
 * whether it passed and which main source lines it executed.
 */
public final class CoverageLabeler {

    private CoverageLabeler() {
    }

    public static void main(String[] args) throws Exception {
        Object agent = Class.forName("org.jacoco.agent.rt.RT").getMethod("getAgent").invoke(null);
        Method reset = agent.getClass().getMethod("reset");
        Method data = agent.getClass().getMethod("getExecutionData", boolean.class);
        reset.setAccessible(true);
        data.setAccessible(true);
        try (Writer out = Files.newBufferedWriter(Path.of(args[0]), StandardCharsets.UTF_8)) {
            out.write("{\"versions\":[\n");
            for (int i = 1; i < args.length; i++) {
                if (i > 1) {
                    out.write(",\n");
                }
                out.write(label(Path.of(args[i]), agent, reset, data));
                out.flush();
            }
            out.write("\n]}\n");
        }
    }

    static String label(Path version, Object agent, Method reset, Method data) throws Exception {
        Path build = Files.createTempDirectory("tp-label");
        Path mainOut = build.resolve("main");
        Path testOut = build.resolve("test");
        StringBuilder json = new StringBuilder("{\"dir\":").append(str(version.getFileName().toString()));
        String error = compile(version.resolve("src/main/java"), mainOut, System.getProperty("java.class.path"));
        if (error == null) {
            error = compile(version.resolve("src/test/java"), testOut,
                    mainOut + File.pathSeparator + System.getProperty("java.class.path"));
        }
        if (error != null) {
            return json.append(",\"compiled\":false,\"error\":").append(str(error)).append("}").toString();
        }
        json.append(",\"compiled\":true,\"executable\":")
                .append(linesJson(analyze(mainOut, new ExecutionDataStore(), false)));
        json.append(",\"tests\":{");
        List<String> testClasses = testClasses(version.resolve("src/test/java"));
        try (URLClassLoader loader = new URLClassLoader(
                new URL[] {mainOut.toUri().toURL(), testOut.toUri().toURL()},
                CoverageLabeler.class.getClassLoader())) {
            Thread.currentThread().setContextClassLoader(loader);
            Launcher launcher = LauncherFactory.create();
            boolean first = true;
            for (String name : testClasses) {
                reset.invoke(agent);
                SummaryGeneratingListener summary = new SummaryGeneratingListener();
                LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                        .selectors(selectClass(loader.loadClass(name))).build();
                launcher.execute(request, summary);
                ExecutionDataStore store = new ExecutionDataStore();
                ExecutionDataReader reader = new ExecutionDataReader(
                        new ByteArrayInputStream((byte[]) data.invoke(agent, false)));
                reader.setExecutionDataVisitor(store);
                reader.setSessionInfoVisitor(new SessionInfoStore());
                reader.read();
                long failed = summary.getSummary().getTotalFailureCount();
                long run = summary.getSummary().getTestsFoundCount();
                json.append(first ? "" : ",").append(str(name)).append(":{\"passed\":").append(failed == 0 && run > 0)
                        .append(",\"tests\":").append(run)
                        .append(",\"covered\":").append(linesJson(analyze(mainOut, store, true))).append("}");
                first = false;
            }
        } finally {
            Thread.currentThread().setContextClassLoader(CoverageLabeler.class.getClassLoader());
            deleteTree(build);
        }
        return json.append("}}").toString();
    }

    static String compile(Path sources, Path out, String classpath) throws IOException {
        Files.createDirectories(out);
        List<File> files;
        try (Stream<Path> walk = Files.walk(sources)) {
            files = walk.filter(p -> p.toString().endsWith(".java")).map(Path::toFile).toList();
        }
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        StringWriter errors = new StringWriter();
        try (StandardJavaFileManager fm = javac.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            boolean ok = javac.getTask(errors, fm, null,
                    List.of("-d", out.toString(), "-g", "--release", "21", "-cp", classpath, "-nowarn"),
                    null, fm.getJavaFileObjectsFromFiles(files)).call();
            return ok ? null : errors.toString();
        }
    }

    /** Source path -> lines: executable lines (covered=false) or executed lines (covered=true). */
    static Map<String, TreeSet<Integer>> analyze(Path classes, ExecutionDataStore store, boolean covered)
            throws IOException {
        CoverageBuilder builder = new CoverageBuilder();
        new Analyzer(store, builder).analyzeAll(classes.toFile());
        Map<String, TreeSet<Integer>> lines = new TreeMap<>();
        for (IClassCoverage c : builder.getClasses()) {
            if (c.getSourceFileName() == null) {
                continue;
            }
            String path = "src/main/java/" + c.getPackageName() + "/" + c.getSourceFileName();
            for (int line = c.getFirstLine(); line > 0 && line <= c.getLastLine(); line++) {
                int status = c.getLine(line).getStatus();
                boolean take = covered
                        ? status == ICounter.FULLY_COVERED || status == ICounter.PARTLY_COVERED
                        : status != ICounter.EMPTY;
                if (take) {
                    lines.computeIfAbsent(path, k -> new TreeSet<>()).add(line);
                }
            }
        }
        return lines;
    }

    static List<String> testClasses(Path testRoot) throws IOException {
        List<String> names = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(testRoot)) {
            walk.filter(p -> p.toString().endsWith("Test.java")).sorted().forEach(p -> {
                String rel = testRoot.relativize(p).toString();
                names.add(rel.substring(0, rel.length() - ".java".length()).replace(File.separatorChar, '.'));
            });
        }
        return names;
    }

    static String linesJson(Map<String, TreeSet<Integer>> lines) {
        StringBuilder sb = new StringBuilder("{");
        lines.forEach((path, set) -> {
            if (sb.length() > 1) {
                sb.append(',');
            }
            sb.append(str(path)).append(":").append(set.toString().replace(" ", ""));
        });
        return sb.append('}').toString();
    }

    static String str(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        sb.append(String.format("\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    static void deleteTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).forEach(p -> p.toFile().delete());
        }
    }
}
