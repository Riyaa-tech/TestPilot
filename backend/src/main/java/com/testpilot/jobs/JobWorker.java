package com.testpilot.jobs;

import com.testpilot.jobs.JobHandler.PermanentJobFailure;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Runs queued jobs with the matching {@link JobHandler}, retrying failures with backoff. */
@Component
public class JobWorker {

    private static final Logger log = LoggerFactory.getLogger(JobWorker.class);

    private final JobQueue queue;
    private final Map<String, JobHandler> handlers;

    public JobWorker(JobQueue queue, List<JobHandler> handlers) {
        this.queue = queue;
        this.handlers = handlers.stream()
            .collect(Collectors.toMap(JobHandler::type, Function.identity()));
    }

    /** Runs due jobs one after another, at most {@code max}. Returns how many ran. */
    public int runPending(int max) {
        int ran = 0;
        while (ran < max) {
            Optional<JobQueue.Job> job = queue.claim();
            if (job.isEmpty()) {
                break;
            }
            run(job.get());
            ran++;
        }
        return ran;
    }

    private void run(JobQueue.Job job) {
        JobHandler handler = handlers.get(job.type());
        if (handler == null) {
            queue.failed(job.id(), "no handler for job type " + job.type());
            return;
        }
        try {
            handler.handle(job.payload());
            queue.done(job.id());
        } catch (PermanentJobFailure e) {
            giveUp(handler, job, e.getMessage());
        } catch (Exception e) {
            // Only the exception type and message: never request details that could hold a token.
            String error = e.getClass().getSimpleName() + ": " + e.getMessage();
            if (job.attempt() >= JobQueue.MAX_ATTEMPTS) {
                giveUp(handler, job, error);
            } else {
                log.info("Job {} ({}) attempt {} failed, will retry: {}", job.id(), job.type(),
                         job.attempt(), e.getClass().getSimpleName());
                queue.retryLater(job.id(), error, JobQueue.backoff(job.attempt() + 1));
            }
        }
    }

    private void giveUp(JobHandler handler, JobQueue.Job job, String reason) {
        log.warn("Job {} ({}) given up after {} attempt(s)", job.id(), job.type(), job.attempt());
        try {
            handler.gaveUp(job.payload(), JobQueue.shorten(reason));
        } finally {
            queue.failed(job.id(), reason);
        }
    }
}
