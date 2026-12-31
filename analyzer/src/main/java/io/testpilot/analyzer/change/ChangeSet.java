package io.testpilot.analyzer.change;

import java.util.List;
import java.util.Map;

/**
 * What an update changed.
 *
 * @param classes changed classes by name
 * @param buildFiles changed build files (pom.xml, build.gradle, ...)
 * @param resourceFiles changed non-Java files under src/ (configuration, resources)
 * @param otherFiles other changed files (README, docs, CI configuration)
 * @param parseErrors changed Java files that could not be parsed
 */
public record ChangeSet(Map<String, ChangedClass> classes, List<String> buildFiles, List<String> resourceFiles,
                        List<String> otherFiles, Map<String, String> parseErrors, int linesChanged,
                        boolean sourcesMissing) {

    public List<ChangedClass> behavioural() {
        return classes.values().stream().filter(ChangedClass::behavioural).toList();
    }

    public List<ChangedClass> behaviouralMain() {
        return behavioural().stream().filter(c -> !c.test()).toList();
    }

    public List<ChangedClass> changedTests() {
        return behavioural().stream().filter(ChangedClass::test).toList();
    }
}
