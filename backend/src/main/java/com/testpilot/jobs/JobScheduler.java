package com.testpilot.jobs;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Polls the job queue every few seconds. Turned off with
 * {@code testpilot.jobs.scheduler-enabled=false} (tests run jobs by hand instead).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "testpilot.jobs.scheduler-enabled", havingValue = "true",
                       matchIfMissing = true)
public class JobScheduler {

    private final JobWorker worker;

    public JobScheduler(JobWorker worker) {
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${testpilot.jobs.poll-interval:2s}", initialDelay = 5_000)
    public void poll() {
        worker.runPending(20);
    }
}
