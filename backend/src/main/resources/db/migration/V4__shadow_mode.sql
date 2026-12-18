-- M9: shadow mode. TestPilot still runs every test, but for each workflow run it also works
-- out which tests its selectors WOULD have picked, and later checks that guess against the
-- real full run. Example: the full run had 1 failing test class, B2 picked it → caught.

-- Background jobs: one job per key at most (asking twice doesn't queue twice).
ALTER TABLE jobs ADD COLUMN dedupe_key  VARCHAR(200) UNIQUE;
ALTER TABLE jobs ADD COLUMN finished_at TIMESTAMPTZ;

-- Static change analysis of one commit against its first parent. Shared by every workflow run
-- of that commit (a re-run doesn't analyse it again).
CREATE TABLE change_analyses (
    id                  BIGSERIAL PRIMARY KEY,
    commit_id           BIGINT       NOT NULL UNIQUE REFERENCES commits (id) ON DELETE CASCADE,
    base_sha            CHAR(40),
    -- DONE: analysed. NO_BASE: a first commit, nothing to compare with. FAILED: gave up.
    status              VARCHAR(16)  NOT NULL CHECK (status IN ('DONE', 'NO_BASE', 'FAILED')),
    analyzer_version    VARCHAR(32)  NOT NULL,
    -- Policy Layer 0: why only the full suite is safe, e.g. {build file changed}. Empty = none.
    full_suite_reasons  TEXT[]       NOT NULL DEFAULT '{}',
    categories          TEXT[]       NOT NULL DEFAULT '{}',
    files_changed       INTEGER      NOT NULL DEFAULT 0,
    -- Test classes that statically reach changed code (any distance; changed tests included).
    impacted_tests      TEXT[]       NOT NULL DEFAULT '{}',
    test_classes_found  INTEGER      NOT NULL DEFAULT 0,
    unmapped_files      INTEGER      NOT NULL DEFAULT 0,
    analysis_ms         BIGINT       NOT NULL DEFAULT 0,
    error               VARCHAR(255),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- What each selector would have picked for one workflow run, and how that turned out.
CREATE TABLE shadow_selections (
    id                BIGSERIAL PRIMARY KEY,
    selection_id      BIGINT       NOT NULL REFERENCES selections (id) ON DELETE CASCADE,
    selector          VARCHAR(32)  NOT NULL,
    -- true: Layer 0 (or a failed analysis) means this selector would have run everything.
    full_suite        BOOLEAN      NOT NULL,
    selected_tests    TEXT[]       NOT NULL DEFAULT '{}',
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- Filled in once the run's FULL results are stored. Only a full run shows what was missed.
    evaluated_at      TIMESTAMPTZ,
    failing_classes   INTEGER,
    caught            INTEGER,
    missed_tests      TEXT[],
    classes_run       INTEGER,
    classes_selected  INTEGER,
    selected_ms       BIGINT,
    total_ms          BIGINT,
    UNIQUE (selection_id, selector)
);

-- One line per repository and selector, e.g. "B2_static: 40 runs, 3 with failures, 1 missed,
-- 22% of the test time".
CREATE VIEW shadow_summary AS
SELECT s.repository_id,
       sh.selector,
       count(*)                                                     AS evaluated_runs,
       count(*) FILTER (WHERE sh.failing_classes > 0)               AS runs_with_failures,
       count(*) FILTER (WHERE sh.caught < sh.failing_classes)       AS runs_with_a_miss,
       count(*) FILTER (WHERE sh.full_suite)                        AS full_suite_runs,
       sum(sh.caught)                                               AS failing_classes_caught,
       sum(sh.failing_classes)                                      AS failing_classes_total,
       round(sum(sh.selected_ms)::numeric / NULLIF(sum(sh.total_ms), 0), 4) AS time_share
FROM shadow_selections sh
JOIN selections s ON s.id = sh.selection_id
WHERE sh.evaluated_at IS NOT NULL
GROUP BY s.repository_id, sh.selector;

CREATE INDEX idx_test_runs_uploaded ON test_runs (uploaded_at DESC);
