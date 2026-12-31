package io.testpilot.analyzer;

import io.testpilot.analyzer.git.BlameLine;
import io.testpilot.analyzer.git.BlameParser;
import io.testpilot.analyzer.git.Commit;
import io.testpilot.analyzer.git.DiffParser;
import io.testpilot.analyzer.git.FileDiff;
import io.testpilot.analyzer.git.LogParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GitParsersTest {

    @Test
    void parsesZeroContextDiffWithAddedRemovedAndRenamedFiles() {
        String diff = """
                diff --git a/src/A.java b/src/A.java
                index 1..2 100644
                --- a/src/A.java
                +++ b/src/A.java
                @@ -3 +3,2 @@ class A {
                -    int x = 1;
                +    int x = 2;
                +    int y = 3;
                @@ -10,2 +11,0 @@
                -    void gone() {
                -    }
                diff --git a/src/New.java b/src/New.java
                new file mode 100644
                --- /dev/null
                +++ b/src/New.java
                @@ -0,0 +1 @@
                +class New {}
                diff --git a/src/Old.java b/src/Moved.java
                similarity index 100%
                rename from src/Old.java
                rename to src/Moved.java
                diff --git a/src/Dead.java b/src/Dead.java
                deleted file mode 100644
                --- a/src/Dead.java
                +++ /dev/null
                @@ -1 +0,0 @@
                -class Dead {}
                """;
        List<FileDiff> files = DiffParser.parse(diff);
        assertThat(files).extracting(FileDiff::status).containsExactly(
                FileDiff.Status.MODIFIED, FileDiff.Status.ADDED, FileDiff.Status.RENAMED, FileDiff.Status.DELETED);
        FileDiff a = files.get(0);
        assertThat(a.hunks()).hasSize(2);
        assertThat(a.hunks().get(0).newStart()).isEqualTo(3);
        assertThat(a.hunks().get(0).newCount()).isEqualTo(2);
        assertThat(a.hunks().get(1).newCount()).isZero();
        assertThat(a.linesAdded()).isEqualTo(2);
        assertThat(a.linesRemoved()).isEqualTo(3);
        assertThat(files.get(2).oldPath()).isEqualTo("src/Old.java");
        assertThat(files.get(2).newPath()).isEqualTo("src/Moved.java");
    }

    @Test
    void parsesNameStatus() {
        assertThat(DiffParser.parseNameStatus("M\tpom.xml\nR087\ta/Old.java\ta/New.java\nA\tb.txt\n"))
                .containsEntry("pom.xml", "M").containsEntry("a/New.java", "R").containsEntry("b.txt", "A");
    }

    @Test
    void parsesLogWithSeparators() {
        String sha1 = "a".repeat(40);
        String sha2 = "b".repeat(40);
        String log = sha2 + "\u001f" + sha1 + "\u001fMei Lin\u001fmei@example.com\u001f2026-03-02T10:15:00+05:30\u001fFix total\u001e\n"
                + sha1 + "\u001f\u001fMei Lin\u001fmei@example.com\u001f2026-03-01T09:00:00+05:30\u001fInitial\u001e\n";
        List<Commit> commits = LogParser.parse(log);
        assertThat(commits).hasSize(2);
        assertThat(commits.get(0).subject()).isEqualTo("Fix total");
        assertThat(commits.get(0).parents()).containsExactly(sha1);
        assertThat(commits.get(1).parents()).isEmpty();
        assertThat(commits.get(0).date().getOffset().getTotalSeconds()).isEqualTo(19800);
    }

    @Test
    void parsesBlamePorcelainReusingCommitDetails() {
        String sha = "c".repeat(40);
        String porcelain = sha + " 3 3 2\nauthor Asha Rao\nauthor-mail <asha@example.com>\nauthor-time 1772440200\n"
                + "author-tz +0530\nsummary Add tax\nfilename src/A.java\n\tint x = 1;\n"
                + sha + " 4 4\n\tint y = 2;\n";
        List<BlameLine> lines = BlameParser.parse("src/A.java", porcelain);
        assertThat(lines).extracting(BlameLine::line).containsExactly(3, 4);
        assertThat(lines).allSatisfy(l -> {
            assertThat(l.author()).isEqualTo("Asha Rao");
            assertThat(l.summary()).isEqualTo("Add tax");
            assertThat(l.time().getEpochSecond()).isEqualTo(1772440200L);
        });
    }
}
