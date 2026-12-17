package com.testpilot.analyzer.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.testpilot.analyzer.Fixtures;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AnalyzerCliTest {

    @TempDir
    Path temp;

    @Test
    void writesJsonForTwoFolders() throws Exception {
        Path head = temp.resolve("head");
        var v1 = Fixtures.bankV1();
        var v2 = Fixtures.edit(v1, Fixtures.INTEREST_CALCULATOR, "* rate)", "* rate * 2)");
        for (String path : v2.paths()) {
            Path target = head.resolve(path);
            Files.createDirectories(target.getParent());
            Files.write(target, v2.readBytes(path).orElseThrow());
        }
        Path out = temp.resolve("result.json");

        int exit = AnalyzerCli.run(new String[] {
            "--base-dir", Fixtures.BANK_V1.toString(), "--head-dir", head.toString(), "--out", out.toString()},
            System.out, System.err);

        assertThat(exit).isZero();
        JsonNode json = JsonMapper.builder().build().readTree(Files.readString(out));
        assertThat(json.get("analyzerVersion").asString()).isNotBlank();
        assertThat(json.at("/analysis/complete").asBoolean()).isTrue();
        assertThat(json.at("/analysis/categories/0").asString()).isEqualTo("METHOD_BODY");
        assertThat(json.at("/analysis/impactedTests")).hasSize(3);
    }

    @Test
    void testDirsOptionFindsTestsInNonStandardFolders() throws Exception {
        // Layout like JFreeChart: source/ and tests/ instead of src/main/java and src/test/java.
        String test = """
            package p;
            import org.junit.jupiter.api.Test;
            class CalcTest { @Test void adds() { new Calc().add(1, 2); } }
            """;
        for (String version : new String[] {"base", "head"}) {
            Path root = temp.resolve(version);
            Files.createDirectories(root.resolve("source/p"));
            Files.createDirectories(root.resolve("tests/p"));
            String body = version.equals("base") ? "a + b" : "a - b";
            Files.writeString(root.resolve("source/p/Calc.java"),
                "package p; public class Calc { public int add(int a, int b) { return " + body + "; } }");
            Files.writeString(root.resolve("tests/p/CalcTest.java"), test);
        }

        assertThat(impactedTests(new String[0])).isEmpty();
        assertThat(impactedTests(new String[] {"--test-dirs", "tests"})).hasSize(1);
    }

    private JsonNode impactedTests(String[] extra) throws Exception {
        Path out = temp.resolve("layout.json");
        var args = new java.util.ArrayList<>(java.util.List.of("--base-dir", temp.resolve("base").toString(),
            "--head-dir", temp.resolve("head").toString(), "--out", out.toString()));
        args.addAll(java.util.List.of(extra));
        assertThat(AnalyzerCli.run(args.toArray(String[]::new), System.out, System.err)).isZero();
        return JsonMapper.builder().build().readTree(Files.readString(out)).at("/analysis/impactedTests");
    }

    @Test
    void wrongArgumentsPrintUsageAndExitWithCode2() {
        var err = new ByteArrayOutputStream();
        int exit = AnalyzerCli.run(new String[] {"--repo", "x"}, System.out,
            new PrintStream(err, true, StandardCharsets.UTF_8));

        assertThat(exit).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("Usage:");
    }

    @Test
    void unknownRevisionFailsWithCode1() {
        var err = new ByteArrayOutputStream();
        int exit = AnalyzerCli.run(new String[] {"--repo", temp.toString(), "--base", "a", "--head", "b"},
            System.out, new PrintStream(err, true, StandardCharsets.UTF_8));

        assertThat(exit).isEqualTo(1);
        assertThat(err.toString(StandardCharsets.UTF_8)).startsWith("Analysis failed");
    }
}
