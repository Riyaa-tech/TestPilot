package io.testpilot.analyzer.select;

import java.util.List;

/**
 * TestPilot's answer for one update.
 *
 * <ul>
 *   <li>{@code SELECTIVE}: only the tests the model is confident about (plus changed tests)</li>
 *   <li>{@code EXPANDED}: the model was not confident enough for some change, so tests found by
 *       dependency analysis were added</li>
 *   <li>{@code FULL}: run every test (last resort: build change, code no test reaches, unreadable code)</li>
 *   <li>{@code NONE}: nothing that tests can observe changed (comments, README, ...)</li>
 * </ul>
 */
public record Selection(Mode mode, String reason, List<SelectedTest> tests, int totalTests, String modelVersion) {

    public enum Mode { SELECTIVE, EXPANDED, FULL, NONE }
}
