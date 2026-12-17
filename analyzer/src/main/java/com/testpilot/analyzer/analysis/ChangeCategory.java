package com.testpilot.analyzer.analysis;

/** Summary labels for a whole change, used for dataset stratification and the dashboard. */
public enum ChangeCategory {
    METHOD_BODY,
    METHOD_SIGNATURE,
    METHOD_ADDED,
    METHOD_REMOVED,
    FIELD_ADDED,
    FIELD_CHANGED,
    CLASS_ADDED,
    CLASS_REMOVED,
    CLASS_HEADER,
    TEST_CODE,
    /** A Java file changed only in comments or formatting. */
    COSMETIC_ONLY,
    BUILD_FILE,
    CI_CONFIG,
    MAIN_RESOURCE,
    TEST_RESOURCE,
    DOCUMENTATION,
    OTHER_FILE,
    /** Heuristic: a changed element is a web endpoint (Spring MVC / JAX-RS annotations). */
    API_ENDPOINT,
    /** Heuristic: a changed element is data access (repository, entity, query annotations). */
    DATA_ACCESS
}
