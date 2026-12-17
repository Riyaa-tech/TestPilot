package com.testpilot.analyzer.analysis;

import com.testpilot.analyzer.java.JavaFileModel.TestFramework;

/**
 * A runnable test class.
 *
 * @param testMethodCount         own test methods plus inherited ones from abstract base classes
 * @param matchesSurefireDefaults whether Maven Surefire runs it by default
 *                                ({@code Test*}, {@code *Test}, {@code *Tests}, {@code *TestCase})
 */
public record TestClassInfo(
    String fqn,
    String path,
    TestFramework framework,
    int testMethodCount,
    boolean matchesSurefireDefaults) {
}
