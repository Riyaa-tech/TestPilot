package com.testpilot.analyzer.files;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FileClassifierTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "src/main/java/com/bank/Account.java,                 JAVA_MAIN",
        "core/src/main/java/com/bank/Account.java,            JAVA_MAIN",
        "src/test/java/com/bank/AccountTest.java,             JAVA_TEST",
        "api/src/integrationTest/java/com/bank/ApiIT.java,    JAVA_TEST",
        "src/testFixtures/java/com/bank/Fixtures.java,        JAVA_TEST",
        "pom.xml,                                             BUILD_FILE",
        "core/pom.xml,                                        BUILD_FILE",
        "build.gradle.kts,                                    BUILD_FILE",
        "gradle/libs.versions.toml,                           BUILD_FILE",
        ".mvn/wrapper/maven-wrapper.properties,               BUILD_FILE",
        ".github/workflows/ci.yml,                            CI_CONFIG",
        "src/main/resources/application.yml,                  MAIN_RESOURCE",
        "src/main/resources/db/migration/V2__loans.sql,       MAIN_RESOURCE",
        "src/test/resources/fixtures/loan.json,               TEST_RESOURCE",
        "README.md,                                           DOCUMENTATION",
        "docs/architecture.png,                               DOCUMENTATION",
        "LICENSE,                                             DOCUMENTATION",
        "scripts/deploy.sh,                                   OTHER",
        "Dockerfile,                                          OTHER",
    })
    void classifiesByConvention(String path, FileCategory expected) {
        assertThat(FileClassifier.classify(path)).isEqualTo(expected);
    }
}
