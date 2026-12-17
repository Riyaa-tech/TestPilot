package com.testpilot.analyzer.files;

import java.util.List;

/**
 * Where a project keeps its test sources, when it does not follow Maven/Gradle conventions.
 *
 * <p>Example: JFreeChart keeps tests in {@code tests/org/jfree/...}. With
 * {@code new SourceLayout(List.of("tests"))} every file under {@code tests/} is test code.
 * The default ({@link #CONVENTIONAL}) has no explicit folders and relies on conventions only.
 * Real build files declare this too (Maven {@code <testSourceDirectory>}, Gradle source sets).
 */
public record SourceLayout(List<String> testRoots) {

    public static final SourceLayout CONVENTIONAL = new SourceLayout(List.of());

    public SourceLayout {
        testRoots = testRoots.stream()
            .map(root -> root.replace('\\', '/').replaceAll("^\\./", "").replaceAll("/+$", ""))
            .filter(root -> !root.isEmpty())
            .toList();
    }

    /** True if the path lies inside one of the explicit test folders. */
    public boolean isInTestRoot(String path) {
        return testRoots.stream().anyMatch(root -> path.startsWith(root + "/"));
    }
}
