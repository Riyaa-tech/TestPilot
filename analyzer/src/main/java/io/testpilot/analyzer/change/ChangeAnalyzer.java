package io.testpilot.analyzer.change;

import io.testpilot.analyzer.git.FileDiff;
import io.testpilot.analyzer.git.Hunk;
import io.testpilot.analyzer.java.ClassInfo;
import io.testpilot.analyzer.java.SourceIndex;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Maps the lines of a diff to classes and methods of the new version.
 *
 * <p>Example: a hunk {@code @@ -31 +31 @@} in OrderService.java whose line 31 lies inside
 * {@code calculateTotal()} gives a changed class {@code shop.service.OrderService} with changed method
 * {@code calculateTotal}.
 */
public final class ChangeAnalyzer {

    /** File names of build files: a change to one can affect every test. */
    public static final Set<String> BUILD_FILES = Set.of("pom.xml", "build.gradle", "build.gradle.kts",
            "settings.gradle", "settings.gradle.kts", "gradle.properties", "gradle-wrapper.properties");

    /** Lines that change no behaviour: blank, comments, imports, package declaration. */
    private static final Pattern NO_BEHAVIOUR =
            Pattern.compile("^\\s*(//.*|/\\*.*|\\*.*|\\*/.*|import\\s.*|package\\s.*)?$");

    private ChangeAnalyzer() {
    }

    public static ChangeSet analyze(List<FileDiff> diffs, SourceIndex index, Map<String, String> files) {
        Map<String, ClassBuilder> classes = new LinkedHashMap<>();
        List<String> build = new ArrayList<>();
        List<String> resources = new ArrayList<>();
        List<String> other = new ArrayList<>();
        Map<String, String> errors = new LinkedHashMap<>();
        int lines = 0;
        boolean missing = false;
        for (FileDiff f : diffs) {
            String path = f.path();
            lines += f.linesAdded() + f.linesRemoved();
            String fileName = path.substring(path.lastIndexOf('/') + 1);
            if (BUILD_FILES.contains(fileName)) {
                build.add(path);
                continue;
            }
            if (!path.endsWith(".java")) {
                (path.startsWith("src/") || path.contains("/src/") ? resources : other).add(path);
                continue;
            }
            if (f.newPath() == null) {    // deleted file: the class is gone from the new version
                String name = classNameFromPath(f.oldPath());
                classes.computeIfAbsent(name, n -> new ClassBuilder(n, f.oldPath(), ChangedClass.Kind.DELETED,
                        SourceIndex.isTestPath(f.oldPath()))).touch(true, null, f.linesRemoved());
                continue;
            }
            if (index.parseErrors().containsKey(f.newPath())) {
                errors.put(f.newPath(), index.parseErrors().get(f.newPath()));
                continue;
            }
            if (!files.containsKey(f.newPath())) {
                missing = true;
                continue;
            }
            ChangedClass.Kind kind = switch (f.status()) {
                case ADDED -> ChangedClass.Kind.ADDED;
                case RENAMED -> ChangedClass.Kind.RENAMED;
                default -> ChangedClass.Kind.MODIFIED;
            };
            for (Hunk h : f.hunks()) {
                boolean behavioural = !onlyNoBehaviour(h.removed()) || !onlyNoBehaviour(h.added());
                List<Integer> newLines = new ArrayList<>();
                if (h.newCount() > 0) {
                    for (int l = h.newStart(); l <= h.newEnd(); l++) {
                        newLines.add(l);
                    }
                } else {      // pure removal: git gives the line before the removed block
                    newLines.add(Math.max(h.newStart(), 1));
                    newLines.add(h.newStart() + 1);
                }
                for (int l : newLines) {
                    ClassInfo c = index.classAt(f.newPath(), l);
                    if (c == null) {
                        continue;
                    }
                    String method = behavioural ? c.methodAt(l) : null;
                    classes.computeIfAbsent(c.name(), n -> new ClassBuilder(n, c.path(), kind, c.test()))
                            .touch(behavioural, method, 0);
                }
                ClassInfo first = index.classAt(f.newPath(), newLines.get(0));
                if (first != null) {
                    classes.get(first.name()).lines += h.added().size() + h.removed().size();
                }
            }
            if (f.hunks().isEmpty() && f.status() == FileDiff.Status.RENAMED) {   // pure rename
                for (String name : index.classesIn(f.newPath())) {
                    ClassInfo c = index.get(name);
                    classes.computeIfAbsent(name, n -> new ClassBuilder(n, c.path(), kind, c.test())).touch(true, null, 0);
                }
            }
        }
        Map<String, ChangedClass> out = new LinkedHashMap<>();
        classes.forEach((k, v) -> out.put(k, v.build()));
        return new ChangeSet(out, List.copyOf(build), List.copyOf(resources), List.copyOf(other), errors, lines, missing);
    }

    static boolean onlyNoBehaviour(List<String> lines) {
        return lines.stream().allMatch(l -> NO_BEHAVIOUR.matcher(l).matches());
    }

    /** src/main/java/shop/Order.java -> shop.Order */
    public static String classNameFromPath(String path) {
        String p = path;
        for (String root : List.of("src/main/java/", "src/test/java/")) {
            int i = p.indexOf(root);
            if (i >= 0) {
                p = p.substring(i + root.length());
                break;
            }
        }
        return p.replaceAll("\\.java$", "").replace('/', '.');
    }

    private static final class ClassBuilder {
        final String name;
        final String path;
        final ChangedClass.Kind kind;
        final boolean test;
        boolean behavioural;
        final Set<String> methods = new TreeSet<>();
        int lines;

        ClassBuilder(String name, String path, ChangedClass.Kind kind, boolean test) {
            this.name = name;
            this.path = path;
            this.kind = kind;
            this.test = test;
        }

        ClassBuilder touch(boolean behaviouralChange, String method, int changedLines) {
            behavioural |= behaviouralChange;
            if (method != null) {
                methods.add(method);
            }
            lines += changedLines;
            return this;
        }

        ChangedClass build() {
            return new ChangedClass(name, path, kind, test, behavioural, Set.copyOf(methods), lines);
        }
    }
}
