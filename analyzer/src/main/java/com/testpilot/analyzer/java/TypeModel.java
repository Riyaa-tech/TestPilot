package com.testpilot.analyzer.java;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A top-level type (class, interface, enum, record, annotation). Nested types are folded into
 * their top-level type: the analysis works at "one source file = one class" granularity, which
 * matches how Maven Surefire and Gradle select test classes.
 *
 * @param header           normalised declaration without members (annotations, modifiers,
 *                         type parameters, extends/implements, record components)
 * @param members          members by key, including members of nested types
 * @param supertypeNames   names in extends/implements clauses, as written in the code
 * @param referencedNames  every type-like name used in the code, as written (resolved later)
 * @param testMethodCount  methods annotated with a test annotation (JUnit 4/5, TestNG), plus
 *                         JUnit 3 {@code public void testXxx()} methods if the class extends
 *                         {@code TestCase} directly
 * @param junit3StyleMethodCount unannotated {@code public void testXxx()} methods. They are tests
 *                         only if the class extends {@code TestCase} through other classes,
 *                         e.g. {@code FooTest extends CompilerTestCase extends TestCase}; that
 *                         needs the whole project, so {@code TestDiscovery} decides.
 */
public record TypeModel(
    String fqn,
    String simpleName,
    Kind kind,
    boolean isAbstract,
    Set<String> annotations,
    String header,
    Map<String, MemberModel> members,
    List<String> supertypeNames,
    Set<String> referencedNames,
    int testMethodCount,
    int junit3StyleMethodCount,
    int beginLine,
    int endLine) {

    /** True if an extends clause names JUnit 3's {@code TestCase} itself. */
    public boolean extendsTestCaseDirectly() {
        return supertypeNames.stream().anyMatch(s -> s.equals("TestCase") || s.endsWith(".TestCase"));
    }

    public enum Kind { CLASS, INTERFACE, ENUM, RECORD, ANNOTATION }
}
