package com.testpilot.analyzer.analysis;

/** A Java file that could not be parsed, in the base or head version. */
public record ParseProblem(String path, String version, String message) {
}
