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
