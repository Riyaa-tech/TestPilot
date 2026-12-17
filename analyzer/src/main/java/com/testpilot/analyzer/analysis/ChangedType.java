package com.testpilot.analyzer.analysis;

import com.testpilot.analyzer.java.SourceSet;

/**
 * A top-level type touched by the change.
 *
 * @param dependentCount   how many project classes depend on it (fan-in). High fan-in means a
 *                         shared class, e.g. a utility used everywhere.
 * @param reachedByTests   whether any test class depends on it, directly or indirectly. A changed
 *                         production class that no test reaches is a "novelty" signal.
 */
public record ChangedType(
    String fqn,
    String path,
    SourceSet sourceSet,
    Status status,
    int dependentCount,
    boolean reachedByTests) {

    public enum Status { ADDED, MODIFIED, DELETED, COSMETIC_ONLY }
}
