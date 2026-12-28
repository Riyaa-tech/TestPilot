-- M11: flat, read-only views for exporting a trial to CSV (trial/export.sh). One row per
-- workflow run, and one row per run and shadow selector. Lists are joined with "; ".

CREATE VIEW trial_runs AS
SELECT r.full_name                                            AS repository,
       s.id                                                   AS selection_id,
       s.run_id,
       s.run_attempt,
       c.sha,
       s.created_at                                           AS selected_at,
       t.uploaded_at                                          AS results_at,
       t.run_kind,
       t.tests,
       t.failures + t.errors                                  AS failed_tests,
       t.skipped,
       t.duration_ms,
       (SELECT count(*) FROM test_results x WHERE x.test_run_id = t.id)                  AS test_classes,
       (SELECT count(*) FROM test_results x WHERE x.test_run_id = t.id AND x.outcome = 'FAILED')
                                                              AS failing_classes,
       a.status                                               AS analysis_status,
       array_to_string(a.full_suite_reasons, '; ')            AS layer0_reasons,
       array_to_string(a.categories, '; ')                    AS categories,
       a.files_changed,
       cardinality(a.impacted_tests)                          AS impacted_tests,
       a.test_classes_found,
       a.analysis_ms,
       -- From queueing to done: how long after the selection the shadow analysis was ready.
       round(extract(epoch FROM j.finished_at - j.created_at)::numeric, 1) AS analysis_job_seconds,
       j.attempts                                             AS analysis_attempts
FROM selections s
JOIN repositories r ON r.id = s.repository_id
JOIN commits c ON c.id = s.commit_id
LEFT JOIN test_runs t ON t.selection_id = s.id
LEFT JOIN change_analyses a ON a.commit_id = s.commit_id
LEFT JOIN jobs j ON j.dedupe_key = 'SHADOW_ANALYSIS:' || s.id;

CREATE VIEW trial_shadow AS
SELECT r.full_name                                AS repository,
       sh.selection_id,
       sh.selector,
       sh.full_suite,
       cardinality(sh.selected_tests)             AS picked,
       sh.evaluated_at IS NOT NULL                AS evaluated,
       sh.failing_classes,
       sh.caught,
       array_to_string(sh.missed_tests, '; ')     AS missed_tests,
       sh.classes_run,
       sh.classes_selected,
       sh.selected_ms,
       sh.total_ms
FROM shadow_selections sh
JOIN selections s ON s.id = sh.selection_id
JOIN repositories r ON r.id = s.repository_id;
