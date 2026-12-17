package com.testpilot.analyzer.analysis;

import com.testpilot.analyzer.graph.DependencyGraphBuilder;
import com.testpilot.analyzer.graph.ProjectIndex;
import com.testpilot.analyzer.java.JavaFileModel.TestFramework;
import com.testpilot.analyzer.java.SourceSet;
import com.testpilot.analyzer.java.TypeModel;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Finds runnable test classes: concrete classes in test source folders that have test methods,
 * either their own or inherited from a (usually abstract) base test class.
 *
 * <p>Example: {@code abstract class AbstractBankTest { @Test void hasValidSetup() }} is not
 * runnable itself, but {@code class LoanServiceTest extends AbstractBankTest} is, even if it
 * declared no test methods of its own.
 */
final class TestDiscovery {

    private static final Pattern SUREFIRE_DEFAULT = Pattern.compile("Test.*|.*Test|.*Tests|.*TestCase");

    private TestDiscovery() {
    }

    static List<TestClassInfo> discover(ProjectIndex index) {
        List<TestClassInfo> tests = new ArrayList<>();
        for (ProjectIndex.IndexedType indexed : index.all().values()) {
            TypeModel type = indexed.type();
            if (indexed.file().sourceSet() != SourceSet.TEST || type.kind() != TypeModel.Kind.CLASS
                    || type.isAbstract()) {
                continue;
            }
            int methods = type.testMethodCount() + inheritedTestMethods(index, type.fqn(), new HashSet<>());
            if (methods > 0) {
                tests.add(new TestClassInfo(type.fqn(), indexed.file().path(),
                    framework(index, type.fqn(), new HashSet<>()),
                    methods, SUREFIRE_DEFAULT.matcher(type.simpleName()).matches()));
            }
        }
        return tests;
    }

    /**
     * The test framework from the file's imports, or, if the file imports none (a class that only
     * inherits its tests), from the nearest base test class.
     */
    private static TestFramework framework(ProjectIndex index, String fqn, Set<String> visited) {
        var indexed = index.get(fqn);
        if (indexed.isEmpty() || !visited.add(fqn)) {
            return TestFramework.NONE;
        }
        TestFramework own = indexed.get().file().testFramework();
        if (own != TestFramework.NONE) {
            return own;
        }
        for (String parent : DependencyGraphBuilder.projectSupertypes(index, fqn)) {
            TestFramework inherited = framework(index, parent, visited);
            if (inherited != TestFramework.NONE) {
                return inherited;
            }
        }
        return TestFramework.NONE;
    }

    private static int inheritedTestMethods(ProjectIndex index, String fqn, Set<String> visited) {
        if (!visited.add(fqn)) {
            return 0; // cycle guard for broken code
        }
        int total = 0;
        for (String parent : DependencyGraphBuilder.projectSupertypes(index, fqn)) {
            var parentType = index.get(parent);
            if (parentType.isPresent() && parentType.get().file().sourceSet() == SourceSet.TEST) {
                total += parentType.get().type().testMethodCount() + inheritedTestMethods(index, parent, visited);
            }
        }
        return total;
    }
}
