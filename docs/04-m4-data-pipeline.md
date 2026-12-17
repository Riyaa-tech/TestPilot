# Milestone 4 — Research data pipeline

**Goal:** turn public datasets into clean, checked tables the experiments can trust, and run the first real experiment (E1).

Everything here follows three rules from the project brief:
1. **No made-up data.** Every number below was produced by code in `research/` from a downloaded file whose checksum we verified.
2. **Real, synthetic and derived data are labelled.** Every row says where its label came from (`real_ci`, `real_fault_reconstructed`, `mutation_derived`).
3. **No leakage.** The model may only learn from the past, and this is checked by code, not just promised.

---

## 1. What was built

```
research/
  src/testpilot_research/
    schema.py         table definitions (TEST_RUNS, CHANGES, PAIRS) + validate()
    provenance.py     manifest.json per source: URL, licence, citation, md5
    sources/
      defects4j.py    Defects4J bug metadata → bugs.parquet
      tcpci.py        TCP-CI real CI histories → test_runs.parquet
      rtptorrent.py   RTPTorrent real CI histories → test_runs.parquet
    flaky.py          noise rules: same-commit flips, mass-failure builds
    splits.py         time split + leave-one-project-out, with leakage checks
    discovery.py      screen GitHub projects for our own data collection
    experiments/
      d4j_static.py   E1: static impact vs. real fault-revealing tests
    cli.py            `tp-data` command
  results/            small committed CSVs (summaries only, never raw data)
```

Raw and processed data live outside Git (`TP_DATA_DIR`, default `research/data/`, ignored), because they are large and are other people's data. Only small derived summaries are committed, with a citation.

Run it yourself:

```bash
cd research && python -m venv .venv && .venv/bin/pip install -e ".[dev]"
```

```bash
.venv/bin/tp-data tcpci --root <unpacked TCP-CI datasets/> --archive <TCP-CI-main-dataset.tar.gz>
```

---

## 2. Datasets

| Dataset | What it gives us | Licence | Checked |
|---|---|---|---|
| **TCP-CI** (Yaraghi et al., IEEE TSE 2023, Zenodo 6415365) | real CI test results of 25 Java projects | CC-BY-4.0 | md5 `728804085c757ff5357aa165b4b6384f` ✅ |
| **RTPTorrent** (Mattis et al., MSR 2020, Zenodo 3610999) | real CI test results of 20 Java projects + their Git repositories | CC-BY-4.0 | md5 `977d338cf061f0a79801f0c9bf942555` ✅ |
| **Defects4J** (framework commit `8c16da8`) | 854 real bugs with tests that reveal them | MIT (framework); projects' own | git commit recorded ✅ |

### 2.1 TCP-CI → `TEST_RUNS`

The file format was **checked against the authors' own code** instead of guessed (`entities/execution_record.py` in their repository):

| Raw field | Meaning (verified) | What we store |
|---|---|---|
| `verdict` | 0 success, 1 exception, 2 assertion, 3 unknown | `passed` if 0, else `failed` |
| `duration` | **milliseconds** | `duration_s` = ms / 1000 |
| test name | test **file path** | class name, e.g. `core/src/test/java/a/FooTest.java` → `a.FooTest` |
| `commits` | `#`-joined list of commits in the build | `commit_sha` **only if the build has exactly one commit** |

Why only single-commit builds get a commit: when a build contains 3 commits, we don't know which one is the "head" (the order of that list is not documented). Guessing would quietly attach failures to the wrong change. So we leave it empty, and those rows are simply not used where a commit is needed.

If two modules contain a class with the same name, the module is kept as a prefix (`log4j-api:org.x.FooTest`) — 102 of 13,772 classes.

**Result** (`research/results/tcpci_summary.csv`):

| | Value |
|---|---|
| projects | 25 |
| builds | 21,509 |
| test-class executions | 15,689,348 |
| distinct test classes | 13,772 |
| builds with at least one failure | 3,600 (16.7%) |
| builds with a known single commit | 17,430 (81%) |

Failure rates are very low (median per project ≈ 0.3% of executions). Example: JMRI ran 6.47 million test-class executions and only 313 failed. This is the **class-imbalance** problem the paper has to handle honestly — a model that always says "won't fail" is 99.7% "accurate" and useless.

### 2.2 RTPTorrent → `TEST_RUNS`

My first loader was written from how the TCP-CI authors' code reads RTPTorrent. **The real archive turned out to be different** (their code reads files *they* generated). So the loader was rewritten from RTPTorrent's own `readme.md` and checked on the files:

| Fact (checked) | Consequence |
|---|---|
| The main CSV has one row per **CI job** and test class, with **no build id and no timestamp** | `build_id` = Travis job id; `build_time` is empty |
| Commits per job are in `tr_all_built_commits.csv` | `commit_sha` only when the job tested exactly one commit |
| Travis hands out job ids in increasing order | time order `build_seq` = the smallest job id among jobs that tested the **same commits** |
| `failures`, `errors`, `skipped`, `count` per test class | `failed` if failures + errors > 0; `skipped` if all methods skipped |
| `repo/` holds bare Git repositories of all 20 projects | we can later run the analyzer on the real CI commits |

**Why `build_seq` this way?** One commit is often tested by several jobs (e.g. JDK 7 and JDK 8). They all get the same `build_seq`, and the split never separates equal values. So a commit can't sit in both train and test. A new `build_seq` column was added to `TEST_RUNS` for this (TCP-CI fills it from its timestamps).

**Result** (`research/results/rtptorrent_summary.csv`): 20 projects, 110,126 jobs, **22,539,830** test-class executions, 14,679 jobs with a failure (13.3%), 45% of jobs with a known single commit, median failure rate 0.66%.

**Overlap with TCP-CI.** The TCP-CI authors built part of their data *from* RTPTorrent. **7 projects are in both** (Graylog2, SonarQube, Sling, Jetty, Buck, jcabi-github, Titan), so for those the two datasets are *not* independent. Rule: use TCP-CI for those 7 (it has timestamps and one job per build) and RTPTorrent only for its 13 other projects. That gives **38 distinct projects** in total, none counted twice.

### 2.3 Noise: flaky and mass failures (`flaky.py`)

Not every failure means "this change broke this test". Two rules, both measured on the real data:

**Rule 1 — same-commit flip.** If a test failed on a commit and **also passed on the very same commit** elsewhere, the code didn't change, so that failure wasn't caused by the change.

**Rule 2 — mass failure.** If more than half of a build's test classes failed, the build or its environment broke (compile error, dependency outage). Example: wicket-bootstrap's 22.5% failure rate comes almost entirely (99.6%) from such builds. Any selection catches these, so they would make every method look good.

| | TCP-CI | RTPTorrent |
|---|---|---|
| failures on known commits flagged by rule 1 | 429 of 9,757 (**4.4%**) | 2,298 of 19,639 (**11.7%**) |
| mass-failure builds (rule 2) | 31 | 2,009 |
| share of all failures inside mass-failure builds | **1.3%** | **41.8%** |

How to read this:
- Rule 1 is a **lower bound**: it only sees commits that were tested more than once.
- In RTPTorrent, a "flip" can also be **environment-dependent** (fails on JDK 7, passes on JDK 8 for the same commit). So there it means "flaky *or* environment-specific". Either way the change didn't cause it.
- Without rule 2, about 4 in 10 RTPTorrent failures would be noise. TCP-CI seems to have already removed most of these.
- Flagged rows are **kept and marked**, not deleted, so every number can be reported with and without them.

### 2.4 Defects4J metadata

854 active bugs in 17 projects (10 more are deprecated by the Defects4J authors; we drop them). 85% are fixed in one class; the median fix is 6 lines. Every bug has at least one trigger test (a test that fails on the bug), and in all 854 bugs the trigger test classes are inside Defects4J's `relevant_tests` list (our consistency check). Per-project summary: `research/results/defects4j_summary.csv`.

> **Correction to docs/01:** the M1 report said 835 bugs. That is the v2.0 *release* count; the current framework lists 854 active bugs. docs/01 now says so.

---

## 3. Leak-free splits (`splits.py`)

- **Time split** (RQ1–RQ4): per project, oldest 60% of builds → train, next 20% → validation, newest 20% → test. Builds with the *same timestamp* are never separated.
- **Leave-one-project-out** (RQ5): train on all projects but one, test on the one left out.
- Order comes from `build_seq` (TCP-CI: timestamps; RTPTorrent: job ids grouped by commit).
- `check_time_split()` re-checks on the final data that (a) no build is in two splits and (b) every train build is strictly older than every validation build, which is strictly older than every test build. It is unit-tested with deliberately leaky inputs.

On TCP-CI: 12,893 / 4,314 / 4,302 builds; on RTPTorrent: 67,358 / 21,778 / 20,990 jobs. The check passes on both (TCP-CI: 10 s for 15.7 M rows).

**Finding:** builds with a failure become rarer over time (train 2,545, val 564, test 491). A model calibrated on old data may be over-confident on new data. That is direct motivation for RQ2 (calibration) and the novelty-aware fallback.

---

## 4. Candidate projects for our own data (`discovery.py`)

Only public metadata is read: GitHub search and each repository's **file list**, taken with a shallow, blobless `git clone` (file names only, ~200 KB per repo). No code is downloaded or run.

Rules: permissive licence (Apache-2.0, MIT, BSD, EPL-2.0); not archived or fork; pushed in the last 90 days; Maven/Gradle build at the root; GitHub Actions workflows; ≥ 50 test classes; ≤ 5,000 Java files.

Of the 300 most-starred matching repositories, **132 pass** (87 Maven, 45 Gradle; median 243 test classes). Rejections: few tests 101, too large 52, no Actions 43, no root Maven/Gradle build 42. List: `research/results/candidate_projects.csv`.

This is a **screened pool, not the final selection.** A manual review is still needed, for example:
- `lysine-dev/retrofit` shows ~44k stars, but the well-known Retrofit is `square/retrofit`. Needs a check before use.
- `TheAlgorithms/Java` passes every rule but is a collection of unrelated algorithms, not a real product; its changes don't look like normal development.

---

## 5. Analyzer fixes found by real data

Running on Defects4J found three real gaps in the M3 analyzer, all now fixed and tested (analyzer tests: 48 → 52):

| Problem | Example | Fix |
|---|---|---|
| Tests in non-standard folders were treated as production code | JFreeChart keeps tests in `tests/` | `--test-dirs` option (`SourceLayout`); real build files declare this too |
| JUnit 3 tests that extend `TestCase` *through a base class* were missed | Closure: `AliasStringsTest extends CompilerTestCase extends TestCase` — only 73 of 221 test classes were found | `TestDiscovery` now follows the project's class hierarchy to `TestCase` |
| (Research only) no way to measure what SUBTYPE edges add | — | `--no-subtype-edges` switch for the ablation |

The JUnit 3 bug matters beyond Defects4J: without the fix, a third of Closure's tests could never be selected — a silent safety hole in the product.

---

## 6. Experiment E1 — does static impact find the tests that reveal real bugs?

*Running when this draft was written; results go here.*

---

## 7. Milestone report

*To be completed with the final numbers.*
