package com.testpilot.results;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Test results of one workflow run, as sent by the TestPilot Action.
 *
 * <p>The Action reads the JUnit XML reports on the GitHub runner and sends this small JSON
 * summary, so the server never parses XML from outside (no XXE or "billion laughs" risk).
 *
 * <p>Example:
 * <pre>{"runKind":"FULL","classes":[
 *   {"name":"com.bank.InterestTest","tests":12,"failures":1,"errors":0,"skipped":0,"timeMs":840}]}
 * </pre>
 */
public record ResultsUpload(String runKind, List<ClassResult> classes) {

    public static final int MAX_CLASSES = 20_000;
    public static final int MAX_NAME = 512;
    private static final long MAX_COUNT = 1_000_000;
    private static final long MAX_TIME_MS = 7L * 24 * 3600 * 1000;
    /** Java binary class names: packages, nested classes ($) and digits. */
    private static final Pattern CLASS_NAME = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*");

    public record ClassResult(String name, long tests, long failures, long errors, long skipped,
                              long timeMs) {

        public String outcome() {
            if (failures + errors > 0) {
                return "FAILED";
            }
            return tests > 0 && skipped >= tests ? "SKIPPED" : "PASSED";
        }
    }

    /** Every problem found; empty means the upload is valid. */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (!"FULL".equals(runKind) && !"SELECTED".equals(runKind)) {
            problems.add("runKind must be FULL or SELECTED");
        }
        if (classes == null) {
            problems.add("classes is missing");
            return problems;
        }
        if (classes.size() > MAX_CLASSES) {
            problems.add("too many classes (max " + MAX_CLASSES + ")");
            return problems;
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < classes.size(); i++) {
            ClassResult c = classes.get(i);
            String where = "classes[" + i + "]";
            if (c == null || c.name() == null || c.name().length() > MAX_NAME
                    || !CLASS_NAME.matcher(c.name()).matches()) {
                problems.add(where + ": invalid class name");
                continue;
            }
            if (!seen.add(c.name())) {
                problems.add(where + ": duplicate class " + c.name());
            }
            if (!inRange(c.tests(), MAX_COUNT) || !inRange(c.failures(), c.tests())
                    || !inRange(c.errors(), c.tests()) || !inRange(c.skipped(), c.tests())
                    || c.failures() + c.errors() + c.skipped() > c.tests()) {
                problems.add(where + ": inconsistent counts");
            }
            if (!inRange(c.timeMs(), MAX_TIME_MS)) {
                problems.add(where + ": invalid time");
            }
            if (problems.size() >= 20) {
                break;
            }
        }
        return problems;
    }

    private static boolean inRange(long value, long max) {
        return value >= 0 && value <= max;
    }
}
