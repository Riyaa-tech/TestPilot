package com.testpilot.analyzer.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.testpilot.analyzer.Fixtures;
import com.testpilot.analyzer.snapshot.InMemorySnapshot;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class BatchAnalysisTest {

    @TempDir
    Path temp;

    @Test
    void analysesEveryPairAndKeepsGoingAfterABadOne() throws Exception {
        Path repo = temp.resolve("repo");
        InMemorySnapshot v1 = Fixtures.bankV1();
        InMemorySnapshot v2 = Fixtures.edit(v1, Fixtures.INTEREST_CALCULATOR, "* rate)", "* rate * 2)");
        InMemorySnapshot v3 = Fixtures.edit(v2, Fixtures.MONEY_UTILS,
            "return Math.round(value * 100.0) / 100.0;", "return Math.round(value * 1000.0) / 1000.0;");
        String c1;
        String c2;
        String c3;
        try (Git git = Git.init().setDirectory(repo.toFile()).setInitialBranch("main").call()) {
            c1 = commit(git, repo, v1).name();
            c2 = commit(git, repo, v2).name();
            c3 = commit(git, repo, v3).name();
        }
        Path pairs = temp.resolve("pairs.txt");
        Files.writeString(pairs, "# id base head\n"
            + "a " + c1 + " " + c2 + "\n"
            + "bad " + c1 + " 0000000000000000000000000000000000000000\n"
            + "b " + c2 + " " + c3 + "\n");
        Path out = temp.resolve("out.jsonl");

        int exit = AnalyzerCli.run(new String[] {"--repo", repo.toString(), "--pairs", pairs.toString(),
            "--out", out.toString()}, System.out, System.err);

        assertThat(exit).isZero();
        var mapper = JsonMapper.builder().build();
        List<JsonNode> lines = Files.readAllLines(out).stream().map(mapper::readTree).toList();
        assertThat(lines).extracting(l -> l.get("id").asString()).containsExactly("a", "bad", "b");
        assertThat(lines).extracting(l -> l.get("ok").asBoolean()).containsExactly(true, false, true);

        JsonNode first = lines.get(0).get("result");
        assertThat(first.get("categories").get(0).asString()).isEqualTo("METHOD_BODY");
        assertThat(first.get("javaMainFilesChanged").asInt()).isEqualTo(1);
        assertThat(first.get("impacted")).hasSize(3); // same as the single-run CLI test
        // MoneyUtils change reaches PaymentServiceTest only through PaymentGateway -> StripeGateway
        JsonNode payment = null;
        for (JsonNode impact : lines.get(2).get("result").get("impacted")) {
            if (impact.get("test").asString().endsWith("PaymentServiceTest")) {
                payment = impact;
            }
        }
        assertThat(payment).isNotNull();
        assertThat(payment.get("viaSubtype").asBoolean()).isTrue();
        assertThat(lines.get(0).get("analyzerVersion").asString()).isNotBlank();
    }

    private static RevCommit commit(Git git, Path repo, InMemorySnapshot snapshot) throws Exception {
        for (String path : snapshot.paths()) {
            Path target = repo.resolve(path);
            Files.createDirectories(target.getParent());
            Files.write(target, snapshot.readBytes(path).orElseThrow());
        }
        git.add().addFilepattern(".").call();
        return git.commit().setSign(false).setMessage("v").setAuthor("t", "t@example.com").setCommitter("t", "t@example.com").call();
    }
}
