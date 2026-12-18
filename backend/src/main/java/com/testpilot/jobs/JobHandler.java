package com.testpilot.jobs;

import tools.jackson.databind.JsonNode;

/** Does the work for one job type, e.g. {@code SHADOW_ANALYSIS}. */
public interface JobHandler {

    /** The job type this handler runs. */
    String type();

    /**
     * Does the job. Throwing means "try again later"; {@link PermanentJobFailure} means "give
     * up now" (trying again can't help, e.g. the archive is over the size limit).
     */
    void handle(JsonNode payload) throws Exception;

    /** Called once when the job is given up for good, to record the failure. */
    default void gaveUp(JsonNode payload, String reason) {
    }

    /** A failure that retrying can't fix. */
    class PermanentJobFailure extends Exception {
        public PermanentJobFailure(String message) {
            super(message);
        }
    }
}
