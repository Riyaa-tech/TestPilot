package com.testpilot.analyzer.files;

/** What kind of file a path is. Decides how a change to it is handled. */
public enum FileCategory {
    /** Production Java code, e.g. src/main/java/... */
    JAVA_MAIN,
    /** Test Java code, e.g. src/test/java/... */
    JAVA_TEST,
    /** Maven/Gradle build or dependency files. A change here triggers the full suite (Layer 0). */
    BUILD_FILE,
    /** CI configuration, e.g. .github/workflows. Also a full-suite trigger. */
    CI_CONFIG,
    /** Non-Java files used by production code, e.g. application.yml, SQL migrations. */
    MAIN_RESOURCE,
    /** Non-Java files used by tests, e.g. test fixtures. */
    TEST_RESOURCE,
    /** Documentation that cannot affect tests, e.g. README.md. */
    DOCUMENTATION,
    /** Anything else. Treated as "unknown impact". */
    OTHER
}
