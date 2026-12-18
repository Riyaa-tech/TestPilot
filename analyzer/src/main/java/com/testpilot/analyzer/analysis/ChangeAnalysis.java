package com.testpilot.analyzer.analysis;

import com.testpilot.analyzer.files.FileChange;
import java.util.List;
import java.util.Set;

/**
 * The full result of analysing one change (base version → head version).
 *
 * @param complete             false if any Java file failed to parse. An incomplete analysis
 *                             must lead to the full test suite (policy Layer 0).
 * @param unreachedChangedTypes changed or added production classes that no test reaches
 * @param unmappedFiles        changed non-Java files whose effect on tests cannot be traced
 *                             statically (resources, unknown files)
 */
public record ChangeAnalysis(
    String baseLabel,
    String headLabel,
    boolean complete,
    List<FileChange> fileChanges,
    List<ElementChange> elementChanges,
    List<ChangedType> changedTypes,
    Set<ChangeCategory> categories,
    List<TestClassInfo> testClasses,
    List<TestImpact> impactedTests,
    List<String> unreachedChangedTypes,
    List<String> unmappedFiles,
    List<ParseProblem> parseProblems,
    Stats stats) {

    /**
     * Parse problems in files this change added or modified. Unlike {@link #complete()}, which
     * also counts files that never parse in any commit (a fixed blind spot), these are a risk
     * specific to this change: we could not read code that changed (policy Layer 0).
     */
    public List<ParseProblem> changedFileParseProblems() {
        Set<String> changed = new java.util.HashSet<>();
        for (FileChange change : fileChanges) {
            if (change.kind() != FileChange.Kind.DELETED) {
                changed.add(change.path());
            }
        }
        return parseProblems.stream().filter(p -> changed.contains(p.path())).toList();
    }

    /**
     * @param newTypes   production types added
     * @param newMethods production methods/constructors added (including those in new types)
     * @param newFields  production fields added (including those in new types)
     */
    public record Stats(
        int javaFilesInHead,
        int typesInHead,
        int graphEdges,
        int newTypes,
        int newMethods,
        int newFields,
        long analysisMillis) {
    }
}
