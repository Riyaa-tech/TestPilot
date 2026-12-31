package io.testpilot.analyzer.select;

import io.testpilot.analyzer.features.TestFeatures;

import java.util.Collection;
import java.util.Map;

/** Gives each test class a probability that the update affects it (the ML model). */
public interface Scorer {

    /** Test class -> probability. Throws if the model can't be used; the policy then falls back. */
    Map<String, Double> score(Collection<TestFeatures> tests) throws Exception;

    String version();
}
