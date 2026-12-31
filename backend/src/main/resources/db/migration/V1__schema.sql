-- Accounts. password_hash is BCrypt; it is null for accounts created by "Sign in with GitHub".
create table users (
    id            bigserial primary key,
    username      varchar(40)  not null unique,
    email         varchar(254) not null unique,
    password_hash varchar(100),
    github_id     bigint unique,
    github_login  varchar(100),
    created_at    timestamptz  not null default now()
);

-- A GitHub repository a user works on. The GitHub Action authenticates with the project token;
-- only its SHA-256 hash is stored.
create table projects (
    id             bigserial primary key,
    owner_id       bigint       not null references users (id) on delete cascade,
    name           varchar(100) not null,
    repo_owner     varchar(100) not null,
    repo_name      varchar(100) not null,
    default_branch varchar(255) not null default 'main',
    token_hash     char(64)     not null unique,
    token_hint     varchar(8)   not null,
    created_at     timestamptz  not null default now(),
    unique (owner_id, repo_owner, repo_name)
);

-- One code update (a push) as reported by the GitHub Action. "record" keeps the git output and
-- the push event exactly as received, without the source files.
create table updates (
    id              bigserial primary key,
    project_id      bigint       not null references projects (id) on delete cascade,
    before_sha      varchar(40),
    after_sha       varchar(40)  not null,
    branch          varchar(255),
    pushed_at       timestamptz,
    received_at     timestamptz  not null default now(),
    author          varchar(255),
    message         text,
    commits         jsonb        not null,
    changed_files   jsonb        not null,
    changed_classes jsonb        not null,
    blame           jsonb        not null,
    all_tests       jsonb        not null,
    record          jsonb        not null
);
create index updates_project_time on updates (project_id, received_at desc);

-- TestPilot's answer for an update.
create table selections (
    update_id      bigint      primary key references updates (id) on delete cascade,
    mode           varchar(16) not null,
    reason         text        not null,
    total_tests    int         not null,
    selected_count int         not null,
    model_version  varchar(64) not null,
    duration_ms    int         not null
);

-- The tests TestPilot selected, with why and how confident.
create table selected_tests (
    id         bigserial primary key,
    update_id  bigint           not null references updates (id) on delete cascade,
    test_class varchar(500)     not null,
    path       varchar(1000),
    confidence double precision not null,
    reason     text             not null,
    source     varchar(16)      not null
);
create index selected_tests_update on selected_tests (update_id);

-- JUnit results the Action sends back after running the tests.
create table test_results (
    id         bigserial primary key,
    update_id  bigint       not null references updates (id) on delete cascade,
    test_class varchar(500) not null,
    tests      int          not null,
    failures   int          not null,
    errors     int          not null,
    skipped    int          not null,
    time_ms    bigint       not null,
    unique (update_id, test_class)
);
