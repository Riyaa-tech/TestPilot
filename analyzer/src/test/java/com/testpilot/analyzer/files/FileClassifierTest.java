package com.testpilot.analyzer.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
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
        // .java files used as data are not compiled (TCP-CI: steady, sling, buck)
        "lang-java/src/test/resources/Foo$Bar.java,           TEST_RESOURCE",
        "src/main/resources/archetype-resources/src/main/java/A.java, MAIN_RESOURCE",
        "test/com/facebook/buck/cli/testdata/x/Broken.java,   TEST_RESOURCE",
        // ...but inside src/<set>/java a package may have any name: still compiled code
        "core/src/test/java/com/bank/fixtures/LoanFixture.java, JAVA_TEST",
        "core/src/test/java/com/bank/testdata/Builder.java,  JAVA_TEST",
        "src/main/java/com/bank/testdatagen/Gen.java,          JAVA_MAIN",
        "Dockerfile,                                          OTHER",
    })
    void classifiesByConvention(String path, FileCategory expected) {
        assertThat(FileClassifier.classify(path)).isEqualTo(expected);
    }

    @Test
    void explicitTestFoldersOverrideConventions() {
        // JFreeChart layout: production code in source/, tests in tests/.
        var layout = new SourceLayout(List.of("./tests/"));
        assertThat(FileClassifier.classify("tests/org/jfree/chart/ChartTest.java")).isEqualTo(FileCategory.JAVA_MAIN);
        assertThat(FileClassifier.classify("tests/org/jfree/chart/ChartTest.java", layout))
            .isEqualTo(FileCategory.JAVA_TEST);
        assertThat(FileClassifier.classify("source/org/jfree/chart/Chart.java", layout))
            .isEqualTo(FileCategory.JAVA_MAIN);
        // Only whole folder names match: "tests-old/" is not "tests/".
        assertThat(FileClassifier.classify("tests-old/X.java", layout)).isEqualTo(FileCategory.JAVA_MAIN);
        assertThat(FileClassifier.classify("pom.xml", layout)).isEqualTo(FileCategory.BUILD_FILE);
    }
}
