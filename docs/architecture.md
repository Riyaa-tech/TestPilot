# Architecture

## 1. The update record

Before the tests run, `action/testpilot.py select` builds one JSON document per push, using the
git commands below on the runner's checkout (`fetch-depth: 0`, so the history is there):

| Field | Made with | Example |
|---|---|---|
| `repository`, `branch`, `before`, `after` | the push event | `riyaa/shop`, `main`, `376ba01…`, `8f2f136…` |
| `event` | GitHub's push payload, as GitHub sent it | `{"ref": "refs/heads/main", "commits": [...]}` |
| `git.log` | `git log --format=%H%x1f%P%x1f%an%x1f%ae%x1f%aI%x1f%s%x1e before..after` | one line per commit |
| `git.nameStatus` | `git diff --name-status -M before after` | `M  src/main/java/shop/TaxRules.java` |
| `git.diff` | `git diff -U0 -M before after` | the changed lines only |
| `git.blame` | `git blame --porcelain -L a,b before -- file` for each changed range | who last changed the old lines |
| `files` | the Java files at `after` (max 8 MB) | `{"src/main/java/shop/TaxRules.java": "package shop; …"}` |
| `buildTool`, `buildFiles` | files at the root | `maven`, `["pom.xml"]` |

Schema name: `testpilot.update/v1`. The Action sends it to `POST /api/actions/updates` with one of:

- a **GitHub OIDC token** (what the installed workflow uses; `permissions: id-token: write`). The
  backend checks GitHub's signature (keys from
  `https://token.actions.githubusercontent.com/.well-known/jwks`), the issuer, the expiry, that the
  audience is TestPilot's own address, and reads the `repository` claim. The update is filed under
  every project for that repository (for example, two users who both added `asha/shop`).
- a **project token** (`Authorization: Bearer tp_…`, manual setups).

In both cases it then checks that `repository` in the record is the authorized repository, that the
SHAs look like SHAs, and the size (16 MB at most).

### Installing the workflow

"Install workflow" on the Setup tab starts a second GitHub authorization with the scopes
`public_repo,workflow`. After GitHub sends the user back, the backend checks it is the same GitHub
account, then uses the GitHub REST API to write `.github/workflows/testpilot.yml`: either a commit on
the default branch (`PUT /repos/{o}/{r}/contents/{path}`) or a branch `testpilot/install-workflow`
plus a pull request. The token is then removed from the session. The result (commit or pull request
URL) is stored on the project and shown on the Setup tab.

If `before` is all zeros (a new branch) or missing from the history (after a force-push), the
Action compares with the parent of `after` instead.

## 2. Analysis (analyzer module)

1. **Parse git output**: `LogParser` (commits), `DiffParser` (files and changed line ranges,
   including renames), `BlameParser`.
2. **Index the code** with JavaParser (`SourceIndex`): every class, its methods and their line
   ranges, which classes it references, and which methods it calls. Test classes are those under
   `src/test/` whose names end in `Test`, `Tests` or `IT`, or that use `@Test`.
3. **Dependency graph** (`DependencyGraph`): an edge from A to B when class A uses class B. From each
   test class, a breadth-first search gives the distance to every class it can reach.
4. **What changed** (`ChangeAnalyzer`): the changed line ranges are mapped to classes and methods. A
   change that touches only comments, imports or blank lines is marked as not behavioural.
5. **Features** (`FeatureExtractor`): 16 numbers for each test class, for example:
   - `reachable`, `min_distance`: can the test reach a changed class, and in how many steps?
   - `calls_changed_method`: does the test call a method whose body changed?
   - `reaches_changed_method_caller`: does it reach a class that calls a changed method?
   - `name_match`: `TaxRulesTest` ↔ `TaxRules`.
   - `test_changed`, `changed_lines_log`, `max_dependents_log`, …

## 3. Scoring (ml/)

`POST /score` on the Python service takes the features of each test class and answers with a
probability, the **confidence** that the change affects that test. The model is a gradient-boosted
tree ensemble (scikit-learn, 200 trees of depth 3), version `tp-gbm-1`. The service refuses
requests whose feature names don't match the model (HTTP 422), so a backend/model mismatch can't
silently produce wrong scores.

## 4. Selection policy (TestSelector)

In this order:

1. **Full suite (last resort)** if a build file or a resource under `src/` changed, a changed Java
   file couldn't be parsed, a changed file's source is missing, or the project has no tests.
2. **No tests** if nothing behavioural changed (only docs, comments, imports).
3. **Changed tests** always run.
4. **Model**: tests with confidence ≥ 0.5 (`testpilot.selection.threshold`).
5. **Expansion by dependency analysis**:
   - a test with confidence between 0.05 (`expand-floor`) and 0.5 that reaches a changed class is
     added ("Model confidence low (0.21); added by dependency analysis: reaches X, which changed.");
   - if a changed class is reached by no selected test, every test that reaches it is added.
6. **Full suite** if a changed class is reached by no test at all: TestPilot can't tell which
   tests would notice the change, so it doesn't guess.

If the ML service can't be reached, step 4 is skipped and step 5 uses every test that reaches a
changed class.

## 5. Storage (PostgreSQL)

`users`, `projects` (the project token is stored only as a SHA-256 hash), `updates` (commits,
changed files, changed classes, blame summary, the full record), `selections`, `selected_tests`
(class, reason, confidence, source) and `test_results`. Migrations: Flyway,
`backend/src/main/resources/db/migration`.

## 6. Dashboard API (session cookie + CSRF token)

| Endpoint | Used for |
|---|---|
| `/oauth2/authorization/github` | Sign in with GitHub (GitHub's own page); the only way to sign in |
| `POST /api/auth/logout`, `GET /api/auth/me`, `GET /api/auth/options` | the signed-in user |
| `GET /api/github/repos` | the user's repositories, to pick from when adding a project |
| `GET/POST /api/projects`, `GET/DELETE /api/projects/{id}`, `POST /api/projects/{id}/token` | projects |
| `GET /api/projects/{id}/workflow` | the workflow file TestPilot would install |
| `GET /api/projects/{id}/workflow/install?mode=commit\|pr` | starts the one-click installation |
| `GET /api/projects/{id}/updates` | update history with selections and results |
| `WS /ws/updates` | "new update analysed" events for the signed-in user's projects |

Every `/api/**` endpoint except `/api/auth/options` and the Action's `/api/actions/**` needs a
signed-in session; without one the API answers 401 and the dashboard shows the sign-in page.

## 7. Security

- No passwords: users sign in with GitHub only, on GitHub's own page.
- The installed workflow holds no secret; GitHub's OIDC tokens expire after minutes and are bound to
  one repository and to TestPilot's address.
- Project tokens: 32 random bytes, shown once, stored as a SHA-256 hash, can be rotated.
- The Action's test names are checked against a strict pattern before they reach the shell.
- Repository code is never run by the backend: it is only parsed.
- Each user sees only their own projects (other users get 404).
