package com.testpilot.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.testpilot.TestcontainersConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

@SpringBootTest(properties = "testpilot.jobs.scheduler-enabled=false")
@Import({TestcontainersConfig.class, JobQueueIntegrationTest.Handlers.class})
class JobQueueIntegrationTest {

    /** Fails until {@code failuresLeft} reaches 0; "never" always fails; "fatal" gives up at once. */
    static final AtomicInteger failuresLeft = new AtomicInteger();
    static final List<String> handled = new CopyOnWriteArrayList<>();
    static final List<String> gaveUp = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class Handlers {
        @Bean
        JobHandler testHandler() {
            return new JobHandler() {
                @Override
                public String type() {
                    return "TEST";
                }

                @Override
                public void handle(JsonNode payload) throws Exception {
                    String name = payload.path("name").asString();
                    if ("fatal".equals(name)) {
                        throw new PermanentJobFailure("cannot work");
                    }
                    if ("never".equals(name) || failuresLeft.getAndDecrement() > 0) {
                        throw new IllegalStateException("temporary problem");
                    }
                    handled.add(name);
                }

                @Override
                public void gaveUp(JsonNode payload, String reason) {
                    gaveUp.add(payload.path("name").asString() + ": " + reason);
                }
            };
        }
    }

    @Autowired
    private JobQueue queue;

    @Autowired
    private JobWorker worker;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("TRUNCATE jobs RESTART IDENTITY");
        failuresLeft.set(0);
        handled.clear();
        gaveUp.clear();
    }

    private void makeDue() {
        jdbc.update("UPDATE jobs SET run_after = now() WHERE status = 'PENDING'");
    }

    private Map<String, Object> job() {
        return jdbc.queryForMap("SELECT status, attempts, last_error, run_after > now() AS later FROM jobs");
    }

    @Test
    void theSameKeyIsQueuedOnlyOnce() {
        assertThat(queue.enqueue("TEST", Map.of("name", "a"), "k1")).isTrue();
        assertThat(queue.enqueue("TEST", Map.of("name", "a"), "k1")).isFalse();

        assertThat(worker.runPending(10)).isEqualTo(1);
        assertThat(handled).containsExactly("a");
        assertThat(job()).containsEntry("status", "DONE");
    }

    @Test
    void aFailedJobIsRetriedLaterAndThenSucceeds() {
        failuresLeft.set(1);
        queue.enqueue("TEST", Map.of("name", "b"), "k2");

        worker.runPending(10);
        assertThat(job()).containsEntry("status", "PENDING").containsEntry("attempts", 1)
            .containsEntry("later", true).containsEntry("last_error", "IllegalStateException: temporary problem");
        assertThat(worker.runPending(10)).as("not due yet").isZero();

        makeDue();
        worker.runPending(10);
        assertThat(handled).containsExactly("b");
        assertThat(job()).containsEntry("status", "DONE").containsEntry("attempts", 2);
    }

    @Test
    void aJobIsGivenUpAfterTheLastAttempt() {
        queue.enqueue("TEST", Map.of("name", "never"), "k3");
        for (int i = 0; i < JobQueue.MAX_ATTEMPTS; i++) {
            makeDue();
            worker.runPending(10);
        }
        assertThat(job()).containsEntry("status", "FAILED").containsEntry("attempts", JobQueue.MAX_ATTEMPTS);
        assertThat(gaveUp).containsExactly("never: IllegalStateException: temporary problem");
    }

    @Test
    void aPermanentFailureIsGivenUpAtOnce() {
        queue.enqueue("TEST", Map.of("name", "fatal"), "k4");
        worker.runPending(10);
        assertThat(job()).containsEntry("status", "FAILED").containsEntry("attempts", 1);
        assertThat(gaveUp).containsExactly("fatal: cannot work");
    }

    @Test
    void aJobWhoseWorkerDiedIsTakenAgain() {
        queue.enqueue("TEST", Map.of("name", "c"), "k5");
        assertThat(queue.claim()).isPresent();          // the worker "crashes" here
        assertThat(queue.claim()).as("still locked").isEmpty();

        jdbc.update("UPDATE jobs SET locked_at = now() - interval '1 hour'");
        assertThat(queue.claim()).get().extracting(JobQueue.Job::attempt).isEqualTo(2);
    }

    @Test
    void twoWorkersNeverTakeTheSameJob() throws Exception {
        for (int i = 0; i < 20; i++) {
            queue.enqueue("TEST", Map.of("name", "j" + i), "many" + i);
        }
        List<Thread> threads = new ArrayList<>();
        List<Long> claimed = new CopyOnWriteArrayList<>();
        for (int t = 0; t < 4; t++) {
            Thread thread = new Thread(() -> {
                for (var job = queue.claim(); job.isPresent(); job = queue.claim()) {
                    claimed.add(job.get().id());
                }
            });
            threads.add(thread);
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertThat(claimed).hasSize(20).doesNotHaveDuplicates();
    }

    @Test
    void anUnknownJobTypeFails() {
        queue.enqueue("NOBODY", Map.of(), "k6");
        worker.runPending(10);
        assertThat(job()).containsEntry("status", "FAILED")
            .containsEntry("last_error", "no handler for job type NOBODY");
    }

    @Test
    void backoffGrows() {
        assertThat(JobQueue.backoff(2).toMinutes()).isEqualTo(1);
        assertThat(JobQueue.backoff(3).toMinutes()).isEqualTo(4);
        assertThat(JobQueue.backoff(4).toMinutes()).isEqualTo(16);
    }
}
