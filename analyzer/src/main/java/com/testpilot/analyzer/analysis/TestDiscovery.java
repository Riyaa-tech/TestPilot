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
 *
 * <p>JUnit 3: {@code public void testXxx()} methods count when the class extends {@code TestCase}
 * directly or through project classes, e.g. Closure Compiler's
 * {@code AliasStringsTest extends CompilerTestCase extends TestCase}.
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
            int methods = ownTestMethods(index, type) + inheritedTestMethods(index, type.fqn(), new HashSet<>());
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

    /** Test methods declared in the type itself (see the class comment for JUnit 3). */
    private static int ownTestMethods(ProjectIndex index, TypeModel type) {
        boolean indirectJUnit3 = !type.extendsTestCaseDirectly()
            && inheritsTestCase(index, type.fqn(), new HashSet<>());
        return type.testMethodCount() + (indirectJUnit3 ? type.junit3StyleMethodCount() : 0);
    }

    private static boolean inheritsTestCase(ProjectIndex index, String fqn, Set<String> visited) {
        var indexed = index.get(fqn);
        if (indexed.isEmpty() || !visited.add(fqn)) {
            return false;
        }
        if (indexed.get().type().extendsTestCaseDirectly()) {
            return true;
        }
        for (String parent : DependencyGraphBuilder.projectSupertypes(index, fqn)) {
            if (inheritsTestCase(index, parent, visited)) {
                return true;
            }
        }
        return false;
    }

    private static int inheritedTestMethods(ProjectIndex index, String fqn, Set<String> visited) {
        if (!visited.add(fqn)) {
            return 0; // cycle guard for broken code
        }
        int total = 0;
        for (String parent : DependencyGraphBuilder.projectSupertypes(index, fqn)) {
            var parentType = index.get(parent);
            if (parentType.isPresent() && parentType.get().file().sourceSet() == SourceSet.TEST) {
                total += ownTestMethods(index, parentType.get().type()) + inheritedTestMethods(index, parent, visited);
            }
        }
        return total;
    }
}
