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
 *   <li>{@code src/test/resources/Foo.java}, {@code test/x/testdata/Broken.java} → TEST_RESOURCE (data, not compiled)</li>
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

    // Folders whose .java files are data, not source (e.g. deliberately broken test inputs).
    // Only used outside standard src/<set>/java roots, where a package may have any name.
    private static final Set<String> DATA_FOLDERS = Set.of("testdata", "test-data",
        "archetype-resources");

    private FileClassifier() {
    }

    /**
     * A .java file that is not compiled: inside a source set's {@code resources} folder
     * ({@code src/test/resources/Foo.java}) or a data folder ({@code .../testdata/Broken.java}).
     */
    private static boolean isNonCompiledJava(String lowerPath, java.util.regex.Matcher sourceSet) {
        if (sourceSet.matches()) {
            String kind = sourceSet.group(2).toLowerCase(java.util.Locale.ROOT);
            if (kind.equals("resources")) {
                return true;
            }
            if (kind.equals("java")) {
                return false;  // src/<set>/java/...: compiled, whatever the package is called
            }
        }
        for (String segment : lowerPath.split("/")) {
            if (DATA_FOLDERS.contains(segment)) {
                return true;
            }
        }
        return false;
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
            if (isNonCompiledJava(lower, matcher)) {
                // Java text used as data (templates, test inputs): never compiled, never in the graph.
                return isTestSourceSet ? FileCategory.TEST_RESOURCE : FileCategory.MAIN_RESOURCE;
            }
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
