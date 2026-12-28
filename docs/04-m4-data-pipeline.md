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
| failures on known commits flagged by rule 1 | 429 of 9,757 (**4.4%**) | 769 of 19,639 (**3.9%**) — *corrected in M5, see note* |
| mass-failure builds (rule 2) | 31 | 2,009 |
| share of all failures inside mass-failure builds | **1.3%** | **41.8%** |

How to read this:
- Rule 1 is a **lower bound**: it only sees commits that were tested more than once.
- **Correction (M5):** the first version of rule 1 also counted a pass in another job of the *same* build (e.g. JDK 7 fails, JDK 8 passes) and reported 2,298 (11.7%) for RTPTorrent. Such a failure is often a real regression on one configuration, not flakiness, and it wiped out most of okhttp's later labels. Rule 1 now counts only a pass in a **different CI build** (builds rebuilt from consecutive Travis job ids; docs/05). TCP-CI has one job per build, so its number is unchanged.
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

### 6.1 Set-up (simple version)

For each of the 854 active Defects4J bugs:

1. **Before** = the fixed program (correct code + Defects4J's tests).
2. **After** = the fixed program with Defects4J's `src.patch` applied. That patch goes fixed → buggy, so it puts the bug back. Example: if the fix changed `a - b` to `a + b`, the patch changes it back. This acts as "a developer introduces this bug".
3. Run our analyzer on before → after (`--test-dirs` from Defects4J's `dir-layout.csv`), and compare its selection with:
   - **trigger tests**: the tests that really fail on the bug. This is the ground truth: was the bug caught?
   - **`relevant_tests`**: Defects4J's *dynamic* list of test classes that load a changed class when run.

**No circular validation:** the ground truth comes from Defects4J (tests really run), not from our analyzer. Code: `research/src/testpilot_research/experiments/d4j_static.py`; per-bug results: `research/results/e1_d4j_static.csv`; per-project table: `research/results/e1_d4j_summary.csv`.

### 6.2 Results (all 854 bugs, 17 projects)

| Metric | Result |
|---|---|
| bugs where **every** trigger test class was selected | **854 / 854 (100%)** |
| bugs where every dynamic `relevant_tests` class was selected | 851 / 854 (99.6%) |
| share of all test classes selected — median | **95.0%** |
| share of all test classes selected — mean | 81.9% |
| share of test classes that are dynamically relevant — median | **35.9%** |
| distance from failing test to changed class (farthest trigger) | 1 hop: 507 · 2: 209 · 3: 84 · 4: 42 · 5+: 12 |
| analyzer time per bug (full parse, no cache) | median 13.6 s |

> **Re-run note (E7, 2026-12-28):** E1 was re-run with the current analyzer (byte-identical to the jar that built the training data). Every number in this table is unchanged. 7 Math bugs select one test class fewer, because a documentation example file is no longer read as code (Deviation 1); Math's mean share in `e1_d4j_summary.csv` moves from 59.3% to 59.2%. Details: `research/results/e7/e1_rerun/README.md`.

Per project, the median selected share ranges from **5.4% (Commons Lang)** to **100% (Jackson, JxPath)**. Lang's classes are small, independent utilities. In Jackson almost everything depends on almost everything (a central `ObjectMapper`).

**What this means — in one example.** For a typical Closure bug, static analysis selects ~205 of ~216 test classes, but only a fraction of them actually run the changed code, and usually just 1–2 fail. Static selection is **safe but saves almost nothing**. That is the measured version of the M3 Commons Lang finding (339/341 tests reachable), and it is the gap the risk model (Layer 2) has to close without losing the safety the static layer gives.

**Why does static select so much more than the dynamic list?** Class-level dependencies are coarse. If `FooTest` uses `Foo`, and `Foo` *mentions* `Bar` anywhere (even in a method the test never calls), a change to `Bar` selects `FooTest`. Over 2–4 hops this reaches nearly everything in tightly connected projects.

### 6.3 Where static selection missed something (none were failing tests)

| Bug | Missed relevant class | Cause | Fixable? |
|---|---|---|---|
| Cli-16 | `ClassValidatorTest` | the test loads classes **by name** (`"org.apache.commons.cli2.Option"`) through reflection | not by static analysis; this is one reason the full-suite fallback exists |
| Math-77, Math-86 | `CholeskySolverTest` | the class exists **twice** (`src/test/` and an unused `src/experimental/`); the analyzer kept the wrong copy | yes: read the build's source folders (planned with build parsing in M7) |

### 6.4 Bugs E1 found in our own analyzer (fixed, with regression tests)

E1 was also a strong test of the analyzer. On the way to 854/854 it exposed:

1. JUnit 3 tests that extend `TestCase` through a base class were missed (section 5).
2. Tests in non-standard folders (`tests/`) were treated as production code (section 5).
3. **Class names starting with `$`** were dropped: Gson's `$Gson$Types` is used only via static calls, and a "type names start with a capital letter" rule threw those calls away. **Gson-14, 16 and 18 selected 0 tests** until this was fixed. After the fix all 18 Gson bugs were re-run; a scan of every project's full history shows only Gson has such class names, so all 854 results match the fixed analyzer.

Experiment-side fixes: Defects4J patches are applied like the framework does (`-p1`, then `-p0` for old SVN patches, then `-p2`), and old Joda-Time revisions keep the project in a `JodaTime/` subfolder.

### 6.5 Threats to validity (for the paper)

- **Trigger tests are often written together with the fix.** In real life, those tests might not exist yet when the bug is introduced. E1 measures "if the revealing test exists, does selection include it?".
- **Minimized changes.** Defects4J patches contain only the bug-relevant lines (median 6). Real commits are bigger, which makes static selection *larger*, not smaller. So 95% is likely an under-estimate for real commits.
- **Class level only.** Our analyzer, like Maven Surefire and Gradle, selects whole test classes. Method-level selection would be finer, but it isn't what CI tools run.

### 6.6 Ablation: what do SUBTYPE edges add?

A SUBTYPE edge says "code that uses interface `PaymentGateway` may run its implementation `StripeGateway`". Do we need them, or do they only make the selection bigger? Same analyzer jar, same bugs, with and without these edges (`--no-subtype-edges`), on a fixed sample: the first 10 bugs of every project (166 bugs). Files: `research/results/e1_ablation_uses_only.csv`, paired table `e1_ablation_paired.csv`.

| | With SUBTYPE edges | USES edges only |
|---|---|---|
| bugs caught | **166 / 166** | 163 / 166 |
| dynamic relevant classes all selected | 100% | 97.0% |
| share of test classes selected — median | 90.8% | 81.0% |
| share of test classes selected — mean | 80.2% | 62.9% |

Per project, the effect varies a lot: Collections 90.8% → 0.7%, Math 98.7% → 24.3%, Chart 86.4% → 21.9%, but Jackson, Jsoup, Mockito and Time barely change.

**The 3 misses are all JxPath (bugs 1, 3, 4).** JxPath's tests talk to the abstract class `JXPathContext`; the bug is in an implementation that is reachable **only** through an extends/implements link.

**Decision:**
- SUBTYPE edges **stay** in the safe static layer. Dropping them loses real bugs.
- "The only path to this test goes through a SUBTYPE edge" becomes a **feature for the risk model** (`path_has_subtype_edge`, already in the `PAIRS` schema). The model can then learn when these long, indirect paths matter, instead of us deciding by hand.

## 7. Milestone report

**Completed**
- `research/` Python package: schema with validation, provenance manifests with md5 checks, `tp-data` CLI
- Loaders for TCP-CI (25 projects, 15.7 M executions) and RTPTorrent (20 projects, 22.5 M executions), format checked against the authors' code and readme; overlap rule (7 shared projects → 38 distinct)
- Noise rules measured on real data: same-commit flips (4.4% / 11.7% of failures) and mass-failure builds (1.3% / 41.8%)
- Leak-free time split and leave-one-project-out folds, with checks that fail loudly on leakage
- Defects4J metadata loader (854 active bugs) and **experiment E1 on all 854 bugs**, plus a 166-bug SUBTYPE ablation
- Candidate project screening: 300 screened → 132 pass the automatic rules
- 5 analyzer fixes found by real data (JUnit 3 via base class, `tests/` folders, `$` class names, plus experiment-side patch levels and the Joda-Time subfolder)
- Correction of the Defects4J count in docs/01

**Tests:** analyzer 53/53, research 34/34, backend 6/6, ML service 1/1, frontend 2/2. CI runs all of them (a `research` job was added).

**Key research results so far**
1. Static class-level selection catches **100%** of the 854 real bugs but selects a **median 95%** of test classes, while only a median 36% actually run the changed code. Safe, but almost no saving: this is the measured gap for the risk model.
2. SUBTYPE edges are needed for safety (without them 3/166 bugs are missed) but cost a lot of selection; "path through a SUBTYPE edge" becomes a model feature.
3. Real CI failure data is very imbalanced (median ≈ 0.3–0.7% of executions fail) and noisy (up to 42% of failures in mass-failure builds); both must be handled before training.
4. Failing builds become rarer over time in the TCP-CI time split, so calibration drift (RQ2) is a real issue, not a hypothetical one.

**Known issues / not done**
- **Analyzer batch mode was planned for M4 but not built.** E1 took ~3.4 hours of summed per-bug time (median 13.6 s per bug, checkout included) (one JVM and a full parse each time). It is now the first item of M5, because running over CI histories needs it.
- The candidate pool still needs a **manual review** (e.g. `lysine-dev/retrofit`, `TheAlgorithms/Java`, section 4).
- Duplicate class names across source folders (Math-77/86) need build-file source roots (M7).
- The analyzer has not yet been run on the CI histories (TCP-CI/RTPTorrent commits), so there is no `PAIRS` table yet.
- Raw datasets live in a temporary workspace; re-downloading is scripted and checksum-verified, but it takes ~20 min.

**Overall progress:** ~35% (M1–M4).

**Next milestone — M5: Training data and first models.**
1. Analyzer batch mode (one JVM, parse cache across commits of a repository).
2. Run the analyzer over the CI commits (RTPTorrent ships the Git repositories) → `CHANGES` and `PAIRS` tables with history features computed strictly from the past.
3. Baselines B2 (static), B3 (history), then the first risk model (B4) with calibration measured (RQ2), using the leak-free splits.
4. Manual review of the candidate pool and pick 5–10 projects for our own collection.

**Still open from earlier milestones (they affect M5–M6 scope):** team size, deadline, a machine or cloud credits for running full test suites and mutation testing, and the paper venue/format.
