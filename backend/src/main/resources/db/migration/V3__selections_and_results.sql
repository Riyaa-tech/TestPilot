-- M8: what TestPilot told each workflow run, and what the tests then did.

-- One answer to one workflow run ("which tests for commit abc123?").
CREATE TABLE selections (
    id              BIGSERIAL PRIMARY KEY,
    repository_id   BIGINT       NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    commit_id       BIGINT       NOT NULL REFERENCES commits (id) ON DELETE CASCADE,
    -- From the signed OIDC token, so a run can't pretend to be another one.
    run_id          BIGINT       NOT NULL,
    run_attempt     INTEGER      NOT NULL,
    event_name      VARCHAR(64),
    policy_version  VARCHAR(32)  NOT NULL,
    decision        VARCHAR(16)  NOT NULL CHECK (decision IN ('FULL', 'EXPANDED', 'SELECTIVE')),
    reason          VARCHAR(32)  NOT NULL,
    reason_text     VARCHAR(255) NOT NULL,
    selected_tests  TEXT[]       NOT NULL DEFAULT '{}',
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- Asking twice in the same run attempt returns the same answer.
    UNIQUE (repository_id, run_id, run_attempt)
);

-- A test class TestPilot has seen in a repository's results.
CREATE TABLE test_cases (
    id             BIGSERIAL PRIMARY KEY,
    repository_id  BIGINT        NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    class_name     VARCHAR(512)  NOT NULL,
    first_seen_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (repository_id, class_name)
);

-- The uploaded results of one selection (one per selection: uploads are idempotent).
CREATE TABLE test_runs (
    id             BIGSERIAL PRIMARY KEY,
    selection_id   BIGINT       NOT NULL UNIQUE REFERENCES selections (id) ON DELETE CASCADE,
    run_kind       VARCHAR(16)  NOT NULL CHECK (run_kind IN ('FULL', 'SELECTED')),
    tests          INTEGER      NOT NULL,
    failures       INTEGER      NOT NULL,
    errors         INTEGER      NOT NULL,
    skipped        INTEGER      NOT NULL,
    duration_ms    BIGINT       NOT NULL,
    uploaded_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Outcome of one test class in one run (test classes are the unit TestPilot selects).
CREATE TABLE test_results (
    test_run_id   BIGINT      NOT NULL REFERENCES test_runs (id) ON DELETE CASCADE,
    test_case_id  BIGINT      NOT NULL REFERENCES test_cases (id) ON DELETE CASCADE,
    outcome       VARCHAR(16) NOT NULL CHECK (outcome IN ('PASSED', 'FAILED', 'SKIPPED')),
    tests         INTEGER     NOT NULL,
    failed_tests  INTEGER     NOT NULL,
    duration_ms   BIGINT      NOT NULL,
    PRIMARY KEY (test_run_id, test_case_id)
);

CREATE INDEX idx_selections_repo_created ON selections (repository_id, created_at DESC);
