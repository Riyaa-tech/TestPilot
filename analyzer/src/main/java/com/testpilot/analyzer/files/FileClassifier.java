package com.testpilot.analyzer.files;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Classifies a path by Maven/Gradle conventions.
 *
 * <p>Examples:
 * <ul>
 *   <li>{@code core/src/main/java/com/bank/Account.java} → JAVA_MAIN</li>
 *   <li>{@code core/src/test/java/com/bank/AccountTest.java} → JAVA_TEST</li>
 *   <li>{@code src/integrationTest/java/...} → JAVA_TEST (any source set whose name contains "test")</li>
 *   <li>{@code pom.xml}, {@code build.gradle.kts}, {@code gradle/libs.versions.toml} → BUILD_FILE</li>
 * </ul>
 */
public final class FileClassifier {

    private static final Set<String> BUILD_FILE_NAMES = Set.of(
        "pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts",
        "gradle.properties", "gradle-wrapper.properties", "maven-wrapper.properties",
        "libs.versions.toml", "gradle.lockfile", "mvnw", "mvnw.cmd", "gradlew", "gradlew.bat",
        "extensions.xml", "lombok.config");

    // src/<sourceSet>/java|resources/... ; group 1 = source set name, group 2 = java|resources|...
    private static final Pattern SOURCE_SET = Pattern.compile("(?:^|.*/)src/([^/]+)/([^/]+)/.*");

    private static final Set<String> DOC_EXTENSIONS = Set.of("md", "adoc", "txt", "rst");

    private FileClassifier() {
    }

    public static FileCategory classify(String path) {
        return classify(path, SourceLayout.CONVENTIONAL);
    }

    /** Like {@link #classify(String)}, but files inside the layout's explicit test folders are tests. */
    public static FileCategory classify(String path, SourceLayout layout) {
        String fileName = path.substring(path.lastIndexOf('/') + 1);
        String lower = path.toLowerCase(Locale.ROOT);

        if (BUILD_FILE_NAMES.contains(fileName) || lower.startsWith(".mvn/") || lower.contains("/.mvn/")
                || lower.startsWith("gradle/") || lower.endsWith(".gradle") || lower.endsWith(".gradle.kts")) {
            return FileCategory.BUILD_FILE;
        }
        if (lower.startsWith(".github/") || lower.startsWith(".gitlab-ci") || lower.equals("jenkinsfile")
                || lower.startsWith(".circleci/") || lower.equals(".travis.yml")) {
            return FileCategory.CI_CONFIG;
        }

        boolean isTestSourceSet;
        var matcher = SOURCE_SET.matcher(path);
        if (layout.isInTestRoot(path)) {
            isTestSourceSet = true;
        } else if (matcher.matches()) {
            isTestSourceSet = matcher.group(1).toLowerCase(Locale.ROOT).contains("test");
        } else {
            // Non-standard layout: fall back to "is there a test folder in the path?"
            isTestSourceSet = lower.contains("/test/") || lower.startsWith("test/");
        }

        if (fileName.endsWith(".java")) {
            return isTestSourceSet ? FileCategory.JAVA_TEST : FileCategory.JAVA_MAIN;
        }
        String extension = fileName.contains(".") ? fileName.substring(fileName.lastIndexOf('.') + 1) : "";
        if (DOC_EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT)) && !matcher.matches()) {
            return FileCategory.DOCUMENTATION;
        }
        if (fileName.equals("LICENSE") || fileName.equals("NOTICE") || lower.startsWith("docs/")) {
            return FileCategory.DOCUMENTATION;
        }
        if (matcher.matches()) {
            return isTestSourceSet ? FileCategory.TEST_RESOURCE : FileCategory.MAIN_RESOURCE;
        }
        return FileCategory.OTHER;
    }
}
