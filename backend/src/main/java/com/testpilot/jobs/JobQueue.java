package com.testpilot.jobs;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A small job queue stored in PostgreSQL, so jobs survive a restart and can be added in the
 * same database transaction as the data they are about.
 *
 * <p>Several workers can share it: a worker claims a job with {@code FOR UPDATE SKIP LOCKED},
 * so two workers never take the same job. Example: selection 42 queues
 * {@code SHADOW_ANALYSIS {"selectionId":42}}; the worker claims it, runs it, marks it DONE.
 */
@Component
public class JobQueue {

    /** Attempts before a job is given up (1 try + 3 retries). */
    public static final int MAX_ATTEMPTS = 4;

    /** A job that crashed mid-run (process killed) is taken again after this long. */
    static final Duration STALE_LOCK = Duration.ofMinutes(15);

    /** A claimed job. {@code attempt} counts from 1. */
    public record Job(long id, String type, JsonNode payload, int attempt) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public JobQueue(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Queues a job unless one with the same key was queued before. Returns true if queued. */
    public boolean enqueue(String type, Map<String, ?> payload, String dedupeKey) {
        return jdbc.sql("""
                INSERT INTO jobs (type, payload, dedupe_key) VALUES (:type, CAST(:payload AS jsonb), :key)
                ON CONFLICT (dedupe_key) DO NOTHING""")
            .param("type", type).param("payload", json.writeValueAsString(payload))
            .param("key", dedupeKey).update() == 1;
    }

    /** Takes the oldest job that is due (or whose worker died), and marks it RUNNING. */
    public Optional<Job> claim() {
        return jdbc.sql("""
                UPDATE jobs SET status = 'RUNNING', locked_at = now(), attempts = attempts + 1
                WHERE id = (
                    SELECT id FROM jobs
                    WHERE (status = 'PENDING' AND run_after <= now())
                       OR (status = 'RUNNING' AND locked_at < now() - make_interval(secs => :stale))
                    ORDER BY run_after, id
                    FOR UPDATE SKIP LOCKED
                    LIMIT 1)
                RETURNING id, type, payload::text AS payload, attempts""")
            .param("stale", (double) STALE_LOCK.toSeconds())
            .query((rs, n) -> new Job(rs.getLong("id"), rs.getString("type"),
                    json.readTree(rs.getString("payload")), rs.getInt("attempts")))
            .optional();
    }

    public void done(long id) {
        jdbc.sql("UPDATE jobs SET status = 'DONE', finished_at = now(), last_error = NULL WHERE id = :id")
            .param("id", id).update();
    }

    /** Puts the job back to run again after {@code delay}. */
    public void retryLater(long id, String error, Duration delay) {
        jdbc.sql("""
                UPDATE jobs SET status = 'PENDING', locked_at = NULL, last_error = :error,
                                run_after = now() + make_interval(secs => :delay)
                WHERE id = :id""")
            .param("id", id).param("error", shorten(error))
            .param("delay", (double) delay.toSeconds()).update();
    }

    public void failed(long id, String error) {
        jdbc.sql("""
                UPDATE jobs SET status = 'FAILED', finished_at = now(), locked_at = NULL,
                                last_error = :error WHERE id = :id""")
            .param("id", id).param("error", shorten(error)).update();
    }

    /** Wait before attempt {@code nextAttempt}: 1 min, 4 min, 16 min, ... */
    static Duration backoff(int nextAttempt) {
        return Duration.ofMinutes((long) Math.pow(4, Math.max(0, nextAttempt - 2)));
    }

    static String shorten(String text) {
        String t = text == null ? "" : text;
        return t.length() <= 255 ? t : t.substring(0, 252) + "...";
    }
}
