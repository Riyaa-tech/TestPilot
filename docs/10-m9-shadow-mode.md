# M9: Shadow mode

**Goal:** for every real workflow run, work out which tests TestPilot's selectors *would* have run, and check that guess against what really happened. Every test still runs. Nothing is skipped.

**Why first (before the dashboard):** our research showed that a new project needs its own evidence before any selection is safe (docs/08, C10). Shadow mode collects exactly that evidence, on real repositories, at no risk. Example: after 40 full runs of `demo-org/bank`, the summary might say "B2 picked 22% of the test time and caught every failing test class but one". That is the number we need before ever skipping a test.

---

## 1. How it works

```mermaid
sequenceDiagram
  participant R as Actions runner
  participant TP as TestPilot backend
  participant Q as Job queue (PostgreSQL)
  participant W as Worker
  participant GH as GitHub

  R->>TP: POST /api/v1/selections
  TP->>Q: store selection + queue SHADOW_ANALYSIS (one transaction)
  TP-->>R: FULL (as in M8)
  W->>Q: claim job (FOR UPDATE SKIP LOCKED)
  W->>GH: parent of abc123? (if the push webhook didn't say)
  W->>GH: download parent and abc123 (contents:read token)
  W->>W: change analysis in memory → impacted tests, Layer 0 reasons
  W->>TP: store analysis + shadow selections B2, B2+B3
  R->>TP: POST results (FULL run)
  TP->>TP: score each shadow selection (caught, missed, time share)
  TP->>GH: check run, now with a "Shadow mode" section
```

Either half may arrive first. Example: if the test suite takes 30 seconds but the download is slow, the results arrive first. The scoring then happens when the analysis job finishes. Both paths call the same idempotent scoring step, so it never counts a run twice.

### 1.1 The selectors

Both are research baselines from docs/05, so the live numbers can be compared with the offline ones.

| Selector | Picks | Example |
|---|---|---|
| `B2_static` | test classes that statically reach changed code (any distance; changed tests included) | `Interest.rate()` changed → `InterestTest` |
| `B2_B3_history` | B2, plus classes that failed in the repository's last 10 full runs | … plus `AccountTest`, which failed yesterday |

**Layer 0 comes first** (docs/06). If any of these is true, both selectors would run the full suite, and the reason is stored:

- a build file changed (`pom.xml`, `build.gradle`, …);
- CI configuration changed (`.github/workflows/…`);
- a changed Java file could not be parsed;
- a changed Java file was too big to read (over 2 MB);
- the analysis failed, or the commit has no parent to compare with.

**No look-ahead (data leakage).** B3 uses only results that were stored **before** the workflow run asked. Example: run 11 asks at 10:00; run 10's results arrive at 10:05. Run 11's B3 does not see them, exactly as a live selector at 10:00 couldn't have. This is tested (`historyOnlyUsesResultsStoredBeforeTheRunAsked`).

### 1.2 Scoring

Only a FULL run can show what a selection would have missed, so only FULL runs are scored. For each shadow selection:

| Field | Meaning | Example |
|---|---|---|
| `failing_classes` | test classes that failed in the full run | 1 |
| `caught` / `missed_tests` | of those, picked / not picked | 1 / none |
| `classes_selected` / `classes_run` | picked classes that ran / all classes that ran | 1 / 2 |
| `selected_ms` / `total_ms` | test time of the picked classes / of all | 840 / 1000 → 84% |

The database view `shadow_summary` adds these up per repository and selector:

```sql
SELECT r.full_name, s.*
FROM shadow_summary s JOIN repositories r ON r.id = s.repository_id;
-- full_name     | selector      | evaluated_runs | runs_with_failures | runs_with_a_miss | full_suite_runs | ... | time_share
-- demo-org/bank | B2_static     | 40             | 3                  | 1                | 6               | ... | 0.2200
```

A run "with a miss" is one where at least one failing class wasn't picked. This is the paper's main safety measure (docs/01, "change-level miss rate").

### 1.3 The check run

The check run from M8 gains a section like this:

> **Shadow mode** (for evaluation only; every test still ran):
> - `B2_B3_history` would have run 1 of 2 test classes (84% of the test time) and caught 1 of 1 failing classes.
> - `B2_static` would have run 1 of 2 test classes (84% of the test time) and caught 1 of 1 failing classes.

If the analysis hasn't finished when the results arrive, it says "Shadow analysis not finished yet." The database still gets the score later.

---

## 2. Handling repository code safely

The master prompt says: never run repository code inside the backend. Shadow mode **reads** code but never compiles or runs it.

| Risk | Defence | Test |
|---|---|---|
| Running user code | The analyzer only parses Java text (JavaParser). No build, no class loading. | by design |
| Code left on disk | The archive is read into memory and dropped after the analysis. Nothing is written to disk. | by design |
| Zip bomb (a small file that unpacks to gigabytes) | Real unpacked bytes are counted: max 512 MB in total, 100,000 files; files over 2 MB keep only their hash. | `ArchiveSnapshotTest` |
| Path tricks (`../../etc/passwd`, absolute paths, duplicate names) | Every path is checked; the whole archive is refused. | `ArchiveSnapshotTest`, `anUnsafeArchiveIsGivenUpAtOnce…` |
| Token leak through the download redirect | GitHub redirects the download to a short-lived address. We follow it by hand, only to GitHub's download host, and **without** our token. | `GitHubAppClientTest` |
| Too much access | The download token is narrowed to one repository and `contents: read`. TestPilot has no write access to code. | `GitHubAppClientTest` |
| Strange names in URLs | Repository names and SHAs are validated before they go into a URL. | `GitHubAppClientTest` |

An unsafe archive is a **permanent** failure: the job isn't retried, and the run is recorded as "full suite" with the reason. Temporary failures (GitHub down, network) are retried after 1, 4 and 16 minutes, then given up the same way.

**Memory:** one analysis holds two versions of a repository in memory. With the default limits, a very large repository can need over 1 GB. Give the backend container at least 2 GB, or lower the limits in `ArchiveSnapshot.Limits`.

---

## 3. The job queue

A small queue stored in PostgreSQL (`jobs` table), so no extra service (Redis, RabbitMQ) is needed.

- A job is queued **in the same transaction** as its selection. Example: if the server crashes right after storing selection 42, its job is stored too, and runs after the restart.
- Workers claim jobs with `FOR UPDATE SKIP LOCKED`, so several backend instances never take the same job (tested with 4 threads and 20 jobs).
- A job whose worker died is taken again after 15 minutes.
- `dedupe_key` stops the same job being queued twice.
- The worker polls every 2 s. Turn it off with `TESTPILOT_JOBS_ENABLED=false` (e.g. on a web-only instance).

---

## 4. Differences from the research setup (for the paper)

These are deliberate. They must be reported if live shadow results are compared with the offline numbers in docs/05 to docs/08.

1. **B3 window.** Offline, B3 used failures in the last 10 *builds* of the dataset. Live, it uses the last 10 *full runs reported to TestPilot* (the only builds whose results we see).
2. **Unit of selection** is the test class in both, but live class names come from JUnit reports. Nested test classes may be reported under their outer class.
3. **The ML ranker (B4/P) is not in shadow mode yet.** The ML service only has a health check so far. Adding it is a separate step (section 5).
4. **No live results exist yet.** Shadow mode has been tested only against a fake GitHub with a small test project (`BankProject`). No numbers from real repositories are claimed here.

---

## 5. Milestone report (M9)

**Completed**
- **Safe code download** (`ArchiveSnapshot`, `GitHubAppClient.downloadSnapshot`/`parentSha`): in memory, size and path limits, token never forwarded on the redirect.
- **Job queue** (`jobs` package): transactional enqueue, `SKIP LOCKED` claiming, retries with backoff, permanent failures, stale-lock recovery.
- **Shadow analysis job:** parent lookup, change analysis once per commit (re-runs reuse it), Layer 0 reasons.
- **Two shadow selectors** (B2, B2+B3) without look-ahead.
- **Scoring** against full runs, the `shadow_summary` view, and a shadow section in the check run.
- Migration V4; the backend Docker image now builds from the repository root (it includes the analyzer).

**Tests**
- Backend 71/71 (was 37): new unit tests for archives, selectors and scoring; integration tests on real PostgreSQL for the job queue (8) and the whole shadow loop against a fake GitHub (7).
- Analyzer 61/61, Action 29/29, research 76/76 (unchanged).

**Known issues / not done**
- **Not yet run against real GitHub** (same as M8: needs the App registration and a public URL, docs/09 section 3).
- The Docker image build couldn't be checked in this development sandbox (its network proxy blocks Maven inside `docker build`). CI's "Docker images build" job checks it.
- ML ranker not in shadow mode yet (section 4).
- Only Java/Maven-style layouts (`src/main/java`, `src/test/java`) are analysed, as in the research.
- No dashboard yet: the shadow results are in the database and the check runs only. (Added in M10, docs/11.)

**Overall progress: ~78%.**

**Next milestone (M10), proposed:**
- dashboard with GitHub login: projects, runs, and the shadow summary per repository;
- then the ML ranker (calibrated B4 from docs/05) as a third shadow selector.

## Update (M14, 2026-12-29): policy P as a third shadow selector

`P_shadow` joins `B2_static` and `B2_B3_history`. For each workflow run, the backend
(`shadow/PShadowRecorder.java`) sends three things to the ML service (`ml-service/app/scoring.py`):
- the analyzer's change summary;
- every test class, with its static path;
- the earlier full runs, but only those uploaded **before** the run asked.

The ML service computes P's answer with the research package's own functions:
- `history_features`, `features`, `change_facts` and `proposed`;
- the frozen live-candidate model `research/models/p-tcpci-v1` (fold B, α = 0.050119, novelty rule
  off). The model is loaded only after its SHA-256 matches the manifest.

The answer is stored and scored like the other selectors:
- the decision, the reason, and each test class's probability with short reasons, e.g. "reaches
  changed code (distance 1)" or "failed in 3 of the last 10 runs";
- it is shown on the dashboard's run page.

Safety rules:
- TestPilot's own Layer 0 reasons always force the full suite.
- If the ML service is down, P is skipped and everything else carries on.
- **The live answer is still the full suite.** P is shadow-only. docs/17 did not show it safe on
  unseen projects.

Trial exports (`trial_shadow`) now also contain `P_shadow` rows for runs analysed after M14.
Earlier trial data (docs/13) is unchanged.
