package io.testpilot.analyzer.select;

/**
 * One test class TestPilot asks the pipeline to run.
 *
 * @param confidence the model's probability that the update affects this test (0-1)
 * @param source why it is in the selection: the model, dependency analysis, the test itself changed,
 *               or the full suite
 */
public record SelectedTest(String testClass, String path, double confidence, String reason, Source source) {

    public enum Source { MODEL, DEPENDENCY, CHANGED_TEST, FULL_SUITE }
}
