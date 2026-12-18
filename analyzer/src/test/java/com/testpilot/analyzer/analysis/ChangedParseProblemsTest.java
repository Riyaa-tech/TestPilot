package com.testpilot.analyzer.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.testpilot.analyzer.files.FileCategory;
import com.testpilot.analyzer.files.FileChange;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChangedParseProblemsTest {

    @Test
    void onlyProblemsInAddedOrModifiedFilesCount() {
        // Broken.java never parses (unchanged); Loan.java was modified and fails; Old.java was deleted.
        var problems = List.of(
            new ParseProblem("it/sample/src/Broken.java", "head", "Parse error"),
            new ParseProblem("src/main/java/bank/Loan.java", "head", "Parse error"),
            new ParseProblem("src/main/java/bank/Old.java", "base", "Parse error"));
        var changes = List.of(
            new FileChange("src/main/java/bank/Loan.java", FileChange.Kind.MODIFIED, FileCategory.JAVA_MAIN, 3, 1),
            new FileChange("src/main/java/bank/Old.java", FileChange.Kind.DELETED, FileCategory.JAVA_MAIN, 0, 9));
        var analysis = new ChangeAnalysis("base", "head", false, changes, List.of(), List.of(), Set.of(),
            List.of(), List.of(), List.of(), List.of(), problems, null);

        assertThat(analysis.changedFileParseProblems()).extracting(ParseProblem::path)
            .containsExactly("src/main/java/bank/Loan.java");
    }
}
