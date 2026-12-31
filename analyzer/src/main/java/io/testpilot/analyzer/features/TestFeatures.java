package io.testpilot.analyzer.features;

import java.util.List;
import java.util.Map;

/**
 * The model's input for one test class and one update, plus facts used to explain a selection.
 *
 * @param values feature values in the order of {@link FeatureExtractor#NAMES}
 * @param reached changed classes this test reaches, with the distance to each
 */
public record TestFeatures(String testClass, String path, double[] values, Map<String, Integer> reached,
                           List<String> changedMethodsCalled) {

    public double get(String name) {
        return values[FeatureExtractor.NAMES.indexOf(name)];
    }

    public Map<String, Double> asMap() {
        Map<String, Double> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i < values.length; i++) {
            map.put(FeatureExtractor.NAMES.get(i), values[i]);
        }
        return map;
    }
}
