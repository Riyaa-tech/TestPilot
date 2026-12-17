package com.testpilot.analyzer.snapshot;

import static com.testpilot.analyzer.Fixtures.INTEREST_CALCULATOR;
import static org.assertj.core.api.Assertions.assertThat;

import com.testpilot.analyzer.Fixtures;
import com.testpilot.analyzer.analysis.ChangeAnalysis;
import com.testpilot.analyzer.analysis.ChangeAnalyzer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The same change gives the same analysis whether read from Git or from memory. */
class GitCommitSnapshotTest {

    @TempDir
    Path repoDir;

    @Test
    void analysisOfGitCommitsMatchesInMemoryAnalysis() throws Exception {
        InMemorySnapshot v1 = Fixtures.bankV1();
        InMemorySnapshot v2 = Fixtures.edit(v1, INTEREST_CALCULATOR, "* rate)", "* rate * 1.01)")
            .with("src/main/java/com/bank/tax/TaxCalculator.java", "package com.bank.tax; public class TaxCalculator { }");

        try (Git git = Git.init().setDirectory(repoDir.toFile()).setInitialBranch("main").call()) {
            RevCommit first = commit(git, v1, "v1");
            RevCommit second = commit(git, v2, "v2");

            var base = GitCommitSnapshot.at(git.getRepository(), first.name());
            var head = GitCommitSnapshot.at(git.getRepository(), "HEAD");
            assertThat(head.commitSha()).isEqualTo(second.name());

            ChangeAnalysis fromGit = new ChangeAnalyzer().analyze(base, head);
            ChangeAnalysis fromMemory = new ChangeAnalyzer().analyze(v1, v2);

            assertThat(fromGit.fileChanges()).isEqualTo(fromMemory.fileChanges());
            assertThat(fromGit.elementChanges()).isEqualTo(fromMemory.elementChanges());
            assertThat(fromGit.impactedTests()).isEqualTo(fromMemory.impactedTests());
            assertThat(fromGit.unreachedChangedTypes()).containsExactly("com.bank.tax.TaxCalculator");
            assertThat(fromGit.headLabel()).isEqualTo(second.name());
        }
    }

    private RevCommit commit(Git git, InMemorySnapshot snapshot, String message) throws Exception {
        // Replace the working tree with the snapshot's files, then commit everything.
        try (var paths = Files.walk(repoDir)) {
            paths.filter(p -> Files.isRegularFile(p) && !p.startsWith(repoDir.resolve(".git")))
                .forEach(GitCommitSnapshotTest::delete);
        }
        for (String path : snapshot.paths()) {
            Path target = repoDir.resolve(path);
            Files.createDirectories(target.getParent());
            Files.write(target, snapshot.readBytes(path).orElseThrow());
        }
        git.add().addFilepattern(".").setUpdate(false).call();
        git.add().addFilepattern(".").setUpdate(true).call();
        return git.commit().setMessage(message).setAuthor("Fixture", "fixture@example.invalid")
            .setCommitter("Fixture", "fixture@example.invalid").setSign(false).call();
    }

    private static void delete(Path path) {
        try {
            Files.delete(path);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
