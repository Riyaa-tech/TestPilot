-- Sign-in is now only with GitHub: passwords are no longer used or kept.
-- (Accounts that never connected GitHub can no longer sign in; their rows are left untouched.)
alter table users drop column password_hash;

-- The TestPilot workflow TestPilot installed in the repository (commit or pull request).
alter table projects
    add column workflow_status     varchar(20),
    add column workflow_url        varchar(500),
    add column workflow_updated_at timestamptz;

-- GitHub Actions OIDC tokens name the repository: find its projects quickly.
create index projects_repository on projects (lower(repo_owner), lower(repo_name));
