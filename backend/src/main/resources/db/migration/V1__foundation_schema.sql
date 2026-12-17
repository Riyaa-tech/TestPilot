-- M2 foundation schema.
-- Only the tables that GitHub integration (M7) and change analysis (M3) build on first.
-- Analysis, selection and test-history tables are added by later migrations
-- (see docs/01-project-evaluation-report.md, section 11.4).

-- A GitHub App installation on a user or organisation account.
CREATE TABLE installations (
    id                      BIGSERIAL PRIMARY KEY,
    github_installation_id  BIGINT       NOT NULL UNIQUE,
    account_login           VARCHAR(255) NOT NULL,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- A repository connected to TestPilot.
CREATE TABLE repositories (
    id                  BIGSERIAL PRIMARY KEY,
    installation_id     BIGINT        NOT NULL REFERENCES installations (id) ON DELETE CASCADE,
    github_repo_id      BIGINT        NOT NULL UNIQUE,
    full_name           VARCHAR(255)  NOT NULL,
    default_branch      VARCHAR(255)  NOT NULL DEFAULT 'main',
    primary_language    VARCHAR(64),
    -- Target miss risk per change (alpha). 0.01 = accept at most a 1% chance of missing a failure.
    risk_target_alpha   NUMERIC(5, 4) NOT NULL DEFAULT 0.0100
                        CHECK (risk_target_alpha > 0 AND risk_target_alpha < 1),
    enabled             BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- Dashboard users, identified by their GitHub account.
CREATE TABLE users (
    id          BIGSERIAL PRIMARY KEY,
    github_id   BIGINT       NOT NULL UNIQUE,
    login       VARCHAR(255) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Which users may see which repositories (mirrors their GitHub access).
CREATE TABLE user_repo_access (
    user_id        BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    repository_id  BIGINT      NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    role           VARCHAR(32) NOT NULL CHECK (role IN ('VIEWER', 'ADMIN')),
    PRIMARY KEY (user_id, repository_id)
);

-- One row per commit TestPilot has seen. (repository, sha) is unique so that the same
-- commit arriving twice (webhook retry + Action request) is analysed only once.
CREATE TABLE commits (
    id             BIGSERIAL PRIMARY KEY,
    repository_id  BIGINT       NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    sha            CHAR(40)     NOT NULL,
    parent_sha     CHAR(40),
    branch         VARCHAR(255),
    pr_number      INTEGER,
    message        TEXT,
    author_login   VARCHAR(255),
    committed_at   TIMESTAMPTZ,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (repository_id, sha)
);

-- Every webhook delivery, keyed by GitHub's X-GitHub-Delivery header, to ignore duplicates.
CREATE TABLE webhook_deliveries (
    delivery_id    VARCHAR(64)  PRIMARY KEY,
    event          VARCHAR(64)  NOT NULL,
    repository_id  BIGINT       REFERENCES repositories (id) ON DELETE SET NULL,
    status         VARCHAR(32)  NOT NULL CHECK (status IN ('RECEIVED', 'PROCESSED', 'IGNORED', 'FAILED')),
    received_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Simple job queue in Postgres (workers use SELECT ... FOR UPDATE SKIP LOCKED),
-- so we do not need Redis or a message broker at capstone scale.
CREATE TABLE jobs (
    id          BIGSERIAL PRIMARY KEY,
    type        VARCHAR(64)  NOT NULL,
    payload     JSONB        NOT NULL,
    status      VARCHAR(32)  NOT NULL DEFAULT 'PENDING'
                CHECK (status IN ('PENDING', 'RUNNING', 'DONE', 'FAILED', 'CANCELLED')),
    attempts    INTEGER      NOT NULL DEFAULT 0,
    run_after   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    locked_at   TIMESTAMPTZ,
    last_error  TEXT,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_jobs_pending ON jobs (run_after) WHERE status = 'PENDING';
CREATE INDEX idx_commits_repo_created ON commits (repository_id, created_at DESC);
