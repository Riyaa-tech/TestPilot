# Pre-registration E7 (exploratory): policy P on projects its model has never seen

Status: **FROZEN on 2026-12-28 (approved draft 3, commit 16ca0cb). No E7 analysis had been run at freezing.** Once approved, this file is frozen by a commit before any E7 code computes a result. After that, changes are only added as dated deviations in §9, never by editing the plan.

**Changes from draft 1 (2026-12-28), made at your request before freezing:**
- §2.1: what "unseen" means, which target-project data may be used, and how short history is handled.
- §4: a full statistical plan. Project-level cluster bootstrap, paired comparisons, and how small projects are reported.
- §3.3: cold-start P.
  - Correction: draft 1 said "all history features missing (NaN)". That would change what the model sees. Cold start now uses the pipeline's own encoding for a test that has never run.
  - The model's support for that encoding was measured, and it's weak (§3.3).
- §3.4: "caught" on Defects4J now matches E1: every trigger class selected. Detection (at least one trigger class) is reported separately.
  - Correction: draft 1's H5 used "at least one", which doesn't match E1.
- §3.2: the E1 re-run is kept separate, and differences are reported bug by bug.
- §2.4 (new): a sensitivity analysis linking E7a and E7b.

**Changes from draft 2, at your request:**
- §3.5 (new): explicit comparison of full suite, static selection and cold-start P on fully covered bugs, detected bugs and share of test classes selected, with a rule fixed now for what counts as a meaningful improvement over static selection (H6).
- E7b is called an **exploratory stress test** throughout, and the 0.05% exposure limitation is now stated at the top (§0) as well as in §3.3 and §6.

## 0. Status and separation of evidence

> **Main limitation of E7b, read first.** The model saw the cold-start pattern (a test with no earlier runs) in only **0.05% of its training rows** (3,556 of 6,890,872; 45 failures), and only 14 of 10,391 training jobs consisted entirely of such tests. E7b is therefore an **exploratory stress test** of the model far outside the data it learned from. **It is not proof that P generalises to cold-start projects**, whatever the result.

- **Exploratory.** E5 (docs/08) tested only the cost-aware threshold on unseen projects, never P (docs/15, G4). E7a re-uses TCP-CI test windows whose results we have already seen (E3, E5). The rules below are fixed before E7 runs, but the data isn't new to us. E7b uses unseen data, but tests a cold-start version of P (§3.3), not P as frozen.
- **Three kinds of evidence, kept apart in every table and in the paper:**
  1. M7 confirmatory TCP-CI evidence (docs/07–08), unchanged;
  2. E7 exploratory results, only in `research/results/e7/`;
  3. live CI operational results (`results/trial/`).
- **Nothing existing changes.** The original TCP-CI results, the frozen model `research/models/p-tcpci-v1` and its tuned settings, and the original E1 files stay as they are. E7 only adds new files.
- **Never claimed, whatever E7 shows:** that P is better than cost-aware ranking (C4 found the opposite on TCP-CI); that P is safe on unseen projects unless §6's conditions hold.

## 1. Questions and hypotheses

Primary hypotheses (the only ones with pass/fail rules): **H1, H2, H5, H6.** All others are descriptive.

| ID | Question | Supported if (fixed now) |
|---|---|---|
| **H1** (E7a safety) | Does P-LOPO keep its target on TCP-CI projects its model never saw? | Pooled failing-jobs-caught at target 0.95 ≥ **0.93**, **and** the lower end of its 95% project-cluster bootstrap interval ≥ **0.90** |
| **H2** (E7a per-project floor) | Is any single eligible project badly exposed? | Every project with ≥ 10 failing test-window jobs has catch ≥ **0.80** (point estimate) |
| H3 (E7a cost) | How much more test time does not having seen the project cost? | Descriptive: paired difference P-LOPO − P-seen, with 95% interval |
| H4 (E7a vs cost-aware) | How does P-LOPO compare with B4_cost_aware-LOPO? | Descriptive, no direction claimed. "Comparable" only if \|catch diff\| ≤ 0.02 **and** \|time diff\| ≤ 0.05, both point estimates |
| **H5** (E7b safety) | Does cold-start P cover the bug-revealing tests of real bugs? | Share of bugs **fully covered** (§3.4) ≥ **0.95**, **and** the lower end of its exact 95% interval ≥ **0.90** |
| **H6** (E7b improvement over static) | Does cold-start P do meaningfully better than static selection? | Both conditions of §3.5 hold: lower class share by a clear margin **without** losing fully covered bugs |

The thresholds sit below the 0.95 target to allow for expected transfer loss. They were chosen with E5's B4_cost_aware LOPO result in view (catch 0.937), which is a further reason this is exploratory.

## 2. E7a: leave-one-project-out on TCP-CI

### 2.1 What "unseen" means here

For held-out project q:

- **Model training, calibration and threshold or α tuning use no data of q at all.** That means no rows, labels, outcomes or durations of q.
- **At prediction time, q's history features are allowed.** For a test-window build of q, the features describe q's *strictly earlier* builds: how often each test ran and failed, its last failure, its mean duration, and how many earlier builds the project has.
  - This is the same information a CI server has before the build starts. It is how E5 and the M7 evaluation built features, and how the live platform would work.
  - Earlier builds inside q's test window count as history for later ones: yesterday's results are known today.
  - These outcomes are **inputs** to the frozen model and policy. They never fit or tune anything.
- **Short history:**
  - P's own rule stays on: fewer than 20 earlier builds of the project → full suite (Layer 0).
  - On TCP-CI it never fires in the test windows: 0 of 3,469 fold B test jobs have fewer than 20 earlier builds (measured during drafting from build order only).
  - A test class that has never run before gets the pipeline's standard encoding (§3.3). This happens in real CI too, and stays as is.
- Because q's history is used at prediction time, E7a measures "**new to the model, not new to CI**". The fully cold case is §2.4 and §3.

### 2.2 Data, projects and windows

- **Data:** the M7 TCP-CI tables (SHA-256 in docs/15 §2, checked again before running). RTPTorrent isn't used, so the training procedure is that of p-tcpci-v1.
- **Projects:** every TCP-CI project with ≥ 1 labelled failing job in its fold B test window. The list and each project's failing-job count are written to `e7a_projects.csv` **before** any metric is computed. Expected: the 23 projects of E5.
- **Windows:** fold B (train = each project's oldest 60% of builds, validation = 60–80%, test = newest 20%). The test rows are exactly those of E3 fold B and E5.

### 2.3 Procedure for each held-out project q

1. **Model:** `ev.train_rows` with the frozen settings (seed 0, `neg_rate 0.2`), trained on the train windows of all projects except q and calibrated on their validation windows.
2. **Tuning,** on the other projects' pooled validation windows, at targets 0.90, 0.95 and 0.99:
   - P: `e3_policies.tune_p` (same 47-value α grid, novelty choices {off, 1.0, 0.5}, same rule: the cheapest setting reaching the target);
   - B4_cost_aware: `policy.tune_threshold` on p / estimated duration.
3. **Evaluate once** on q's test window. Nothing is re-tuned after seeing it.

**Methods on q's test window** (same rows for all):

| Method | What it is |
|---|---|
| B1 | full suite |
| B2 | static: tests reachable from the change |
| B3 | history: tests that failed in their last 10 builds |
| B2+B3 | union of B2 and B3 |
| B4_cost_aware-LOPO | cost-aware ranking, model and threshold without q |
| **P-LOPO** | **main method:** P, model and α without q |
| P-seen | the frozen p-tcpci-v1 fold B model with its frozen tuned settings, no re-tuning. It saw q's early builds; reference for H3 |

### 2.4 Sensitivity analysis linking E7a and E7b (descriptive, no pass/fail)

**P-LOPO-cold:** P-LOPO on q's test window, but with every history feature of q replaced by the never-run encoding (§3.3), and the < 20-builds rule disabled exactly as in E7b.

It shows, on real CI outcomes, what cold start costs. E7b can't show that, because Defects4J has no CI outcomes.

## 3. E7b: Defects4J, an exploratory stress test (real bugs, projects never seen)

### 3.1 Data and leakage

- **Data:** Defects4J at the recorded framework commit (`8c16da8…`). The bug set is that of E1: active bugs, at most 854.
- **Leakage check:** none of the 17 Defects4J repositories (`d4j_static.REPO_NAMES`) is among the 38 TCP-CI or RTPTorrent projects. Checked by name during drafting.
- **Model and policy:** the frozen p-tcpci-v1 fold B model, with P's frozen setting at target 0.95 (α = 0.050119, novelty → FULL rule off). **Nothing is fitted or tuned on Defects4J.**

### 3.2 E1 re-run with the current analyzer (pre-step)

- **Why:** E1 ran before the analyzer changes of Deviations 1–2 (docs/14, F6).
- **How:** E1's own script (`d4j_static.py`), same options, same bug set. It uses the analyzer built from the current commit. That analyzer's source must equal the source that built `analyzer-v3.jar`, which the training data used; this is checked with `git diff` on `analyzer/` before running. The jar's SHA-256 is recorded.
- **Additive change:** the script also saves each bug's analyzer output (JSON), from which E7b builds its rows (§3.3). E1's computed columns and logic stay unchanged.
- **Outputs:** in `research/results/e7/e1_rerun/`. The original `research/results/e1_*.csv` files are **not** touched.
- **Differences:** `e1_rerun_diff.csv` lists, per bug, every change in status, selected classes, trigger classes found, and fully-covered/detected. A summary table compares old and new totals.
  - If the re-run changes E1's published numbers, docs/04 gets a visible correction note (as in docs/14), and both versions are kept.

### 3.3 Cold-start P: exactly what changes and what doesn't

**Rows.** One row per (bug, test class of the buggy version), built from the analyzer output:
- `static_distance` and `path_has_subtype_edge` from the impacted tests;
- the change row (CHANGES columns) with the same field mapping as `pairs.read_batch`.

If a field that P reads is absent from the analyzer output, the run stops, and the gap is recorded as a deviation before anything is computed.

**History features.** Defects4J has no CI history. Every row gets the encoding that `pairs.history_features` already produces for a test class with no earlier runs:

| Feature | Value | Meaning |
|---|---|---|
| `hist_runs`, `hist_failures`, `hist_recent_failures` | 0 | genuine counts of zero earlier runs |
| `hist_last_failure_age`, `hist_mean_duration_s` | missing (NaN) | undefined without a run |
| `hist_failure_rate` | missing (NaN) | `features()` already sets it to NaN when `hist_runs` = 0 |

- **This is not an imputation.** It is the exact representation the model was trained with for never-run tests.
- **Why not all-NaN:** draft 1's "all NaN" would have been a new representation. `hist_runs` is never missing in the training data, so a gradient-boosted tree would route NaN by its default rule, which gives it a meaning nobody chose.
- **The model's support for this encoding is weak.** In fold B training, never-run rows are 3,556 of 6,890,872 (0.05%), with 45 of 6,525 failures. Only 14 of 10,391 training jobs consisted entirely of never-run tests (measured during drafting). So E7b tests the model far from the data it learned from. The write-up must say so, whatever the result.

**Estimated durations.** No durations exist. `policy.estimated_duration` already falls back to 1 s per test class when a whole job has none, so every class counts once. "Time share" becomes **class share**, and the 70% rule uses class share. No code change is needed.

**Safety rules: exactly one is disabled.**

| Rule | In cold-start P |
|---|---|
| Layer 0: fewer than 20 earlier builds → full suite | **Disabled**, via the existing setting `min_history_builds = 0`. Every Defects4J bug has 0 earlier builds, so this rule would send every bug to the full suite (reported as P-frozen) |
| Layer 0: build file or CI config changed → full suite | Active (Defects4J source patches seldom trigger it) |
| Layer 0: a changed Java file couldn't be parsed → full suite | Active. If the analyzer output lacks `changedParseProblems`, `change_facts` falls back to its existing rule (any incomplete analysis → full suite) |
| Layer 1: tests at distance 0–1 always run | Active |
| Layer 2: risk budget α = 0.050119 | Active, frozen value |
| Layer 3: new or untested code → also run every statically reachable test | Active |
| Layer 3: untested share ≥ threshold → full suite | **Off in the frozen setting itself** (fold B tuning at 0.95 chose "novelty off"). Not changed by E7b |
| Selection > 70% of (estimated) suite → full suite | Active |

**Versions reported:** **P-cold** (main) and **P-frozen** (nothing disabled; expected to be full suite for every bug). Both are reported.

**Baselines:** B1 full suite; B2 static = the analyzer's impacted classes from the E1 re-run.
- History-based selectors (B3, B2+B3) **can't be evaluated** on Defects4J, because there is no history. This is stated as a limit and isn't filled with invented history.
- The roadmap's "history-aware and hybrid on Defects4J" therefore reduces to static selection there.

### 3.4 When is a bug "caught"?

Both definitions use Defects4J's **trigger tests** (tests that fail on the buggy version and pass on the fixed one), mapped to test classes as E1 does (`normalize`).

| Term | Definition | Relation to E1 |
|---|---|---|
| **Fully covered** (primary, H5) | **Every** trigger test class is selected | Same as E1's `caught` (`trigger_found == trigger_classes`) |
| **Detected** (secondary) | **At least one** trigger test class is selected, so CI would go red | Not reported by E1; computed from E1's own columns (`trigger_found ≥ 1`) |

"Detected" means CI would notice the bug. "Fully covered" means every known failing test class ran, which also gives the developer the complete failure picture. The stricter one is primary, to stay consistent with E1 and to avoid choosing the easier criterion.

Bugs whose analysis failed (status ≠ ok in the re-run) are excluded from both and counted in a separate row. If P-cold can't run on a bug (for example, the run-stopping missing-field case), that bug is counted as an analysis failure and reported too; it is never silently dropped.

### 3.5 Comparison: full suite vs static selection vs cold-start P

All three approaches are evaluated on **the same bugs** (those with a successful analysis in the E1 re-run) and reported in one table, pooled and per project:

| Approach | Fully covered bugs | Detected bugs | Test classes selected |
|---|---|---|---|
| B1 full suite | n and % (exact 95% CI) | n and % (exact 95% CI) | 100% by definition |
| B2 static (analyzer's impacted classes, E1 re-run) | n and % (exact 95% CI) | n and % (exact 95% CI) | per-bug share: median, IQR, mean |
| P-cold | n and % (exact 95% CI) | n and % (exact 95% CI) | per-bug share: median, IQR, mean |
| P-frozen (reference) | same | same | same |

"Fully covered" and "detected" stay separate columns, as defined in §3.4. They are never combined into one score.

Full suite is the reference point. It fully covers and detects every analysed bug, at the cost of every test class. Static selection reached 100% fully covered in the original E1 run with a median of 95% of classes selected. So the open question is whether P-cold **saves test classes compared with static selection without losing bugs**, not whether it catches bugs at all.

**H6, decision rule fixed now.** Cold-start P is a *meaningful improvement over static selection* only if both hold:

1. **Cost:** the median per-bug difference in class share (P-cold − B2) is ≤ **−0.10** (at least 10 percentage points fewer classes), the upper end of its 95% bootstrap interval is below 0, and the Wilcoxon signed-rank test gives p < 0.05;
2. **No safety loss:** P-cold's fully covered share is no more than **0.02** below B2's (point estimate), **and** the bugs fully covered by B2 but not by P-cold are at most **1%** of analysed bugs.

Outcomes are described in these terms only:

| Result | Description |
|---|---|
| Both hold | "Cold-start P selected fewer test classes than static selection without losing fully covered bugs (exploratory stress test)" |
| Cost holds, safety fails | "a trade-off: fewer classes but more missed bugs", not an improvement |
| Safety holds, cost fails | "no meaningful improvement over static selection" |
| Both fail | "worse than static selection on this test" |

Detected bugs are reported next to these results but don't decide H6. Every outcome carries the §0 limitation.

## 4. Statistical plan

**Units.**
- E7a: a CI job in a held-out project's test window. A job is failing if ≥ 1 labelled test failed, and caught if ≥ 1 failing test was selected (same as M7).
- E7b: a bug.

**Point estimates.**
- E7a reports pooled (micro: all jobs together) and macro (mean over eligible projects) catch rate and time share. Pooled is primary for H1; macro is reported alongside, because a few large projects dominate pooled values.
- E7b reports shares over bugs, pooled and per project.

**Confidence intervals (all 95%).**

| Estimate | Method |
|---|---|
| E7a pooled metrics and pooled paired differences | **Project-cluster bootstrap:** resample projects with replacement (all their test jobs stay together); 2,000 resamples; seed 0; percentile intervals. This accounts for jobs within one project not being independent. With ~23 clusters the interval is approximate, and is reported as such |
| E7a per-project catch rate | Exact Clopper–Pearson interval on the project's failing jobs |
| E7a per-project time share | Job-level bootstrap within the project (`ev.bootstrap`, 1,000 resamples, seed 0) |
| E7b shares (fully covered, detected) | Exact Clopper–Pearson, pooled and per project |
| E7b pooled shares, clustered by project (secondary) | Project-cluster bootstrap as above (17 clusters) |
| E7b class share | Median, IQR, mean; bootstrap interval for the median (resampling bugs, 2,000, seed 0) |

**Paired comparisons** (always on the same rows).
- E7a, for P-LOPO against each of B4_cost_aware-LOPO, P-seen, B2, B3 and B2+B3:
  - differences in pooled catch and pooled time share, with intervals from the same project-cluster resamples applied to both methods;
  - the number of failing jobs caught by one method but not the other, in each direction;
  - an exact McNemar p-value, labelled descriptive (it ignores clustering).
- E7b, P-cold against B2:
  - discordant bugs for "fully covered" and for "detected", with exact McNemar tests;
  - Wilcoxon signed-rank test on per-bug class share (paired by bug), with the median difference.

**Small projects.**
- E7a projects with fewer than 10 failing test-window jobs are listed individually with their counts and exact intervals, marked "too few failing jobs to judge alone". They are **included in pooled, macro and cluster-bootstrap estimates**, **excluded from H2**, and also summarised as one combined group.
- E7b projects with fewer than 5 bugs: same treatment (listed, included in pooled values, not tested separately).

**Multiplicity.** Only H1, H2, H5 and H6 have decision rules. Everything else is descriptive, and no p-value outside them is used to claim an effect.

## 5. Fixed in advance (things that could otherwise drift)

- Seeds 0 everywhere. Resample counts as in §4.
- No method, target, threshold, project or bug is added or removed after results are seen. Exclusions happen only by the rules above and are counted.
- Inputs are checked against recorded SHA-256s before running (TCP-CI tables, model files via `manifest.json`, analyzer jar).
- Every result file records git commit, input hashes and library versions (`requirements-lock.txt`).
- Memory problems are handled only by the docs/07 rule (fixed `neg_rate`, seed 0).
- New code (LOPO loop, cluster bootstrap, Defects4J row builder) comes with unit tests on small hand-made data, committed **before** it is run on real data. Existing functions are reused unchanged.

## 6. How results will be described

- "P stayed within its safety target on unseen TCP-CI projects (exploratory)" **only if H1 and H2 are both supported**. Otherwise the paper says P is **not** shown to be safe on unseen projects. The live default then stays full suite or shadow mode.
- "Cold-start P fully covered the trigger tests of ≥ 95% of Defects4J bugs" only if H5 is supported. Improvement over static selection is described only by the H6 wording in §3.5.
- Every E7b statement is described as an **exploratory stress test**, and carries the §0 limitation: 0.05% training exposure to the cold-start pattern, and minimized single-bug changes. E7b is never presented as proof of cold-start generalisation.
- H4 is never worded as P being better than cost-aware ranking.
- E7a results never replace or merge with the M7 confirmatory numbers. E7 results are never described as confirmatory.

## 7. Expected compute

- E7a: 23 trainings of about 6.6 M rows each, plus tuning for P (3 curves × 47 α) and B4_cost_aware. Estimated 6–8 hours, run in the background.
- E7b: the E1 re-run (854 analyses, about 1–2 hours) plus fast scoring.

## 8. Order of work after approval

1. Commit this file unchanged: the freeze.
2. Write the code and tests; commit.
3. Run the E1 re-run and its diff.
4. Run E7a and E7b.
5. Write the report.

## 9. Deviations

All added on 2026-12-28, after freezing (5f39a69). None changes a hypothesis, threshold, metric, method or decision rule.

1. **Expected project count (§2.2).** The plan said "Expected: the 23 projects of E5". E5's file actually lists 25 TCP-CI projects, 4 of which (Graylog2, curator, paho.mqtt.java, jcabi-github) have no failing job in their test window. The eligibility rule fixed in §2.2 (≥ 1 failing test-window job) gives **21**. The "23" was a miscount in the draft; the rule was applied unchanged, and the list was written before any metric (`e7a_projects.csv`).
2. **E7a ran in two invocations.** The first was stopped by the session's 2-hour limit for background jobs, during project 19 (thinkaurelius/titan). The runner is resumable by design: the 18 finished projects were kept and titan was recomputed from scratch. Each project is independent with seed 0, so this has no effect on results.
3. **Analyzer jar (§3.2), clarification.** The analyzer rebuilt from the current commit is byte-identical to `analyzer-v3.jar` (same SHA-256), so "built from the current commit" and "same jar as training" both hold.
4. **Code check on the trial repository.** To confirm that E7b's change row equals the analyzer's batch summary, both modes were run on 11 commit pairs of the trial repository (commons-csv-trial): 154 fields, 0 differences. No outcome was read and nothing was tuned. Commons-csv is a Defects4J project (Csv), but this check involves only code formulas, no bug data.
5. **Audit script fix.** The first run of `research/audit/e7_check.py` crashed in its E7b part on a column-name bug in the audit's own merge (pandas adds suffixes only to clashing columns). The audit code was fixed and re-run; no E7 output changed.
6. **Post-hoc diagnostic (not pre-registered).** After seeing that cold-start P chose the full suite for every bug, a diagnostic measured the cold-start probabilities (docs/17 §4). It is labelled as post-hoc everywhere and decides nothing.
