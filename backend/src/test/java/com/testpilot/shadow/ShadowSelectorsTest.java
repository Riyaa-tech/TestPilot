package com.testpilot.shadow;

import static org.assertj.core.api.Assertions.assertThat;

import com.testpilot.analyzer.analysis.ChangeAnalysis;
import com.testpilot.analyzer.analysis.ChangeAnalyzer;
import com.testpilot.analyzer.analysis.TestImpact;
import com.testpilot.shadow.ShadowEvaluator.ClassResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ShadowSelectorsTest {

    private record Outcome(ChangeAnalysis analysis, List<String> reasons) {
        List<String> impacted() {
            return analysis.impactedTests().stream().map(TestImpact::testFqn).sorted().toList();
        }
    }

    private static Outcome analyse(Map<String, String> base, Map<String, String> head,
                                   ArchiveSnapshot.Limits limits) throws IOException {
        ArchiveSnapshot before = ArchiveSnapshot.read(
            new ByteArrayInputStream(BankProject.zip(base)), "base", limits);
        ArchiveSnapshot after = ArchiveSnapshot.read(
            new ByteArrayInputStream(BankProject.zip(head)), "head", limits);
        ChangeAnalysis analysis = new ChangeAnalyzer().analyze(before, after);
        Set<String> oversized = new HashSet<>(before.oversizedPaths());
        oversized.addAll(after.oversizedPaths());
        return new Outcome(analysis, ShadowSelectors.fullSuiteReasons(analysis, oversized));
    }

    private static Outcome analyse(Map<String, String> head) throws IOException {
        return analyse(BankProject.base(), head, ArchiveSnapshot.Limits.DEFAULT);
    }

    @Test
    void aMethodBodyChangeSelectsOnlyTheTestsThatReachIt() throws IOException {
        Outcome o = analyse(BankProject.head());

        assertThat(o.reasons()).isEmpty();
        assertThat(o.impacted()).containsExactly("com.bank.InterestTest");
        assertThat(ShadowSelectors.staticSelection(o.impacted())).containsExactly("com.bank.InterestTest");
    }

    @Test
    void aBuildFileChangeMeansOnlyTheFullSuiteIsSafe() throws IOException {
        Map<String, String> head = BankProject.head();
        head.put("pom.xml", "<project><version>2</version></project>\n");

        assertThat(analyse(head).reasons()).containsExactly("build file changed: pom.xml");
    }

    @Test
    void aCiChangeAlsoMeansTheFullSuite() throws IOException {
        Map<String, String> head = BankProject.base();
        head.put(".github/workflows/ci.yml", "on: push\n");

        assertThat(analyse(head).reasons()).containsExactly("CI configuration changed: .github/workflows/ci.yml");
    }

    @Test
    void aChangedFileThatDoesNotParseMeansTheFullSuite() throws IOException {
        Map<String, String> head = BankProject.base();
        head.put(BankProject.INTEREST, "package com.bank; public class Interest { int rate( { }");

        assertThat(analyse(head).reasons())
            .containsExactly("changed Java file could not be parsed: " + BankProject.INTEREST);
    }

    @Test
    void aChangedJavaFileTooBigToReadMeansTheFullSuite() throws IOException {
        Map<String, String> head = BankProject.base();
        head.put(BankProject.INTEREST, BankProject.interest(2) + "// padding\n".repeat(100));
        var limits = new ArchiveSnapshot.Limits(10_000_000, 1000, 500);

        assertThat(analyse(BankProject.base(), head, limits).reasons())
            .containsExactly("changed Java file too big to analyse: " + BankProject.INTEREST);
    }

    @Test
    void aDocumentationChangeSelectsNothing() throws IOException {
        Map<String, String> head = BankProject.base();
        head.put("README.md", "# Bank\nNow with interest.\n");

        Outcome o = analyse(head);
        assertThat(o.reasons()).isEmpty();
        assertThat(o.impacted()).isEmpty();
    }

    @Test
    void historyAddsRecentlyFailingTestsWithoutDuplicates() {
        assertThat(ShadowSelectors.withHistory(List.of("b.Test", "a.Test"), List.of("c.Test", "a.Test")))
            .containsExactly("a.Test", "b.Test", "c.Test");
    }

    @Test
    void scoringCountsCaughtAndMissedFailuresAndTheTimeShare() {
        List<ClassResult> run = List.of(new ClassResult("a.Test", true, 300),
                                        new ClassResult("b.Test", false, 100),
                                        new ClassResult("c.Test", true, 600));

        var score = ShadowEvaluator.score(false, Set.of("a.Test", "b.Test", "gone.Test"), run);
        assertThat(score.failingClasses()).isEqualTo(2);
        assertThat(score.caught()).isEqualTo(1);
        assertThat(score.missed()).containsExactly("c.Test");
        assertThat(score.classesSelected()).isEqualTo(2);
        assertThat(score.classesRun()).isEqualTo(3);
        assertThat(score.selectedMs()).isEqualTo(400);
        assertThat(score.totalMs()).isEqualTo(1000);

        var full = ShadowEvaluator.score(true, Set.of(), run);
        assertThat(full.caught()).isEqualTo(2);
        assertThat(full.missed()).isEmpty();
        assertThat(full.selectedMs()).isEqualTo(1000);
    }
}
